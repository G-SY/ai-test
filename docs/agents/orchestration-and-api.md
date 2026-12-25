# 评测任务编排与接口

把两个 Agent 串成一条可运行的链路：**建任务 → 规划领域 → 生成要点 → 校验候选 → 看分**。

## 1. 状态机

```
CREATED ──plan──▶ PLANNED ──author──▶ RUBRIC_READY ──judge──▶ JUDGED
   │                 │                     │                     │
   └─────────────────┴─────────────────────┴─────────────────────┴──▶ FAILED（可重跑）
```

| 状态 | 含义 | 可执行动作 |
| --- | --- | --- |
| `CREATED` | 任务已建，只有 PRD | plan |
| `PLANNED` | 已划出业务领域，无检查点 | author（重新 plan 会清空领域与报告） |
| `RUBRIC_READY` | 检查点已生成，可校验 | judge |
| `JUDGED` | 已出校验结果与分数 | 改候选重跑 judge |
| `FAILED` | 任一步抛错，`message` 保留原因 | 重跑对应步骤 |

失败记录的坑：写库动作都在事务里，异常会回滚整个事务。如果在同一个事务里写 `status=FAILED`，这条记录会被一起回滚——看起来就像「失败了但状态没变」。所以失败记录走 `EvalFailureRecorder`，**在控制器里、动作抛错之后**用独立事务写入。

**事务边界（别把模型调用包进事务）**：SQLite 连接池只有 1 个连接（`maximum-pool-size: 1`），事务里等模型会把整个平台堵死——任何别的请求（列表刷新、重复点击）10s 拿不到连接就 500，前端提示「网络异常」。所以 `plan/author/judge/review` **不是** `@Transactional`，统一是「短读 → 事务外调模型 → `TransactionTemplate` 短事务落库」；只有纯读写库的 `create/page/detail/delete/updateRubric` 保留 `@Transactional`。

**领域并行**：`author / judge / review` 每个领域是一次独立模型调用，用 `mapByDomain` 并行（并发度取 `app.agent.rubric-author.concurrency` / `rubric-judge.concurrency`，默认 4），15 个领域不必串行等 15 轮。

**任务级互斥**：同一任务同一时刻只允许一个耗时动作在跑（内存 `Map<taskId, 动作名>`）。重复点击直接返回 400「任务正在执行「生成评测要点」，请等待当前操作完成后再试」；执行期间也不允许删除任务或改要点（避免结果互相覆盖）。

## 2. 接口

统一前缀 `/api/eval/requirement`，权限码见下表。

| 方法 | 路径 | 说明 | 权限码 |
| --- | --- | --- | --- |
| GET | `/` | 任务分页 | `eval:requirement` |
| GET | `/{id}` | 任务详情（含各领域 rubric 与 report） | `eval:requirement` |
| POST | `/` | 新建任务（`title` + `prdText`，可选 `provider`） | `eval:requirement:create` |
| POST | `/parse-file` | **上传 PRD / 候选文件解析成纯文本**（`.md` / `.txt` / `.docx` / `.pdf`，≤20MB） | `eval:requirement:create` 或 `:run` |
| POST | `/{id}/plan` | 阶段 1：规划领域 | `eval:requirement:run` |
| POST | `/{id}/author` | 阶段 2：生成检查点 | `eval:requirement:run` |
| POST | `/{id}/judge` | 阶段 3：校验候选 + 计分 | `eval:requirement:run` |
| POST | `/{id}/review` | **AI 自审要点**（只出意见，不改尺子） | `eval:requirement:review` |
| PUT | `/{id}/domains/{domainId}` | **人工编辑某领域要点**（覆盖式提交） | `eval:requirement:edit` |
| DELETE | `/{id}` | 删除任务（级联领域与报告） | `eval:requirement:delete` |

模型配置接口（菜单「系统管理 → 模型配置」）：

| 方法 | 路径 | 说明 | 权限码 |
| --- | --- | --- | --- |
| GET | `/api/model-configs` | 按功能列出模型配置（API Key 只回显掩码） | `system:model` |
| PUT | `/api/model-configs/{featureCode}` | 保存某功能的接口地址 / 模型 / API Key / 启用（Key 留空表示不改） | `system:model:edit` |
| POST | `/api/model-configs/{featureCode}/test` | 用输入框当前值测连通（不必先保存），失败返回可读原因 | `system:model:edit` |

建任务请求：

```json
{ "title": "EHS 需求评测", "prdText": "# EHS\n## 组织权限\n管理员可以查询用户…", "prdFileName": "spec.md" }
```

校验请求：

```json
{ "candidateText": "管理员可以查询用户并新增用户…", "candidateFileName": "candidate.md" }
```

详情响应（节选）：

```json
{
  "task": { "id": 1, "status": "JUDGED", "provider": "MOCK", "checkpointCount": 4, "parts": 1.0 },
  "prdText": "…",
  "domains": [
    {
      "domainId": "domain_4", "letter": "A", "title": "用户管理", "checkpointCount": 2,
      "rubric": { "groups": [{ "checkpoints": [{ "id": "A01", "title": "查询：…", "anchors": [{"file":"spec.md","start":3,"end":3}] }] }] },
      "report": { "items": [{ "itemId": "A01", "verdict": "pass", "evidence": [{"file":"candidate.md","start":1,"end":1}], "note": "…" }] }
    }
  ]
}
```

## 2.1 AI 自审（只出意见，绝不改尺子）

`mode=review` 在平台上的形态：**Agent 出审计意见 → 人点采纳/忽略 → 采纳的文本填进编辑弹窗 → 人保存才生效**。

**硬边界（代码层面保证，不靠 prompt 自觉）**

| 约束 | 实现 |
| --- | --- |
| 不改检查点 | 自审只写 `eval_domain.review_json`，从不触碰 `rubric_json` |
| 不影响既有分数 | 不删 `eval_report`、不改任务状态、不动 `parts` |
| 失败不污染任务 | 自审异常不把任务标成 `FAILED`（已有产物仍然有效） |
| 意见必须可定位 | `ReviewReportValidator` 校验：severity ∈ P0-P3、PASS 必须零意见、REVISE 必须非空、`checkpointId` 必须真实存在、`suggestedField` 只能是既定字段名 |

**意见结构**（`RubricReview`）：

```json
{
  "domainId": "domain_2",
  "verdict": "REVISE",
  "findings": [{
    "id": "F1", "severity": "P2", "type": "本领域实质问题", "checkpointId": "A01",
    "issue": "该检查点没有写明任何约束…",
    "evidence": "spec.md:3",
    "suggestion": "补充该业务动作的字段与数量限制…",
    "suggestedField": "constraint",
    "suggestedText": "明确该操作的必填字段与数量/长度限制…"
  }]
}
```

`suggestedField` 决定「采纳」怎么落：`title/background/六个维度/anchors` → 填入对应字段；`new_checkpoint` → 追加一条新检查点。没有 `suggestedText` 的意见照样展示，但「采纳」只会打开编辑弹窗让人手写。

**为什么不做自动修正**：改尺子是高风险动作——模型改错一条，整套分数都会偏。所以「采纳」只是一次**表单预填**，落库仍然走人工编辑接口，过的还是同一套 `RubricValidator`。

## 2.2 人工编辑要点

尺子是 AI 造的，但最终得由人拍板——这是平台比 CLI 最实在的一点。

**提交方式**：整份 `DomainRubric` 覆盖式提交（`{ "rubric": {...} }`），前端负责把编辑态还原成该结构。

**校验口径与 AI 完全一致**：人工提交同样过 `RubricValidator`——锚点必须落在 PRD 真实行号内、编号 `A01/A02…` 连续、`behavior` 不超过 2 条、一条只测一个语义点。改坏了直接被拒，并返回具体原因：

```
400 {"code":40000,"message":"检查点 A01 的锚点行号越界：spec.md:1-999（该文件共 4 行）"}
```

**改完必须重评**：尺子变了，旧分数就不成立了。保存成功后自动：

1. 清空该任务的全部 `eval_report`；
2. 任务回到 `RUBRIC_READY`，`pass/fail/parts` 归零；
3. `message` 记录「人工修改了领域「X」的要点（共 N 条），原校验结果已失效」。

界面表现：详情抽屉每个领域有「编辑要点」按钮 → 弹窗里逐条改（标题、业务背景、六个审查维度、来源锚点），支持删条目、加条目；保存后抽屉立刻刷新，校验列回到「未校验」。编号由前端在保存时重排，避免人工增删造成跳号。

## 3. 数据模型

| 表 | 说明 |
| --- | --- |
| `eval_task` | 任务主体：PRD 全文、状态、提供方、统计（领域数/要点数/pass/fail/通过率） |
| `eval_domain` | 领域：规划信息 + `rubric_json`（DomainRubric）+ 检查点数 |
| `eval_report` | 单领域校验结果：`report_json`（JudgeReport）+ 候选快照 + pass/fail 计数 |
| `ai_model_config` | 每个功能一行：`feature_code` / `base_url` / `model_name` / `api_key` / `temperature` / `thinking_enabled` / `enabled`（+ 修改人与时间） |

rubric 与 report 都以 JSON 存原文，避免为「检查点」建一堆列——它们的结构会随 Agent 迭代变化，用 JSON 更稳；统计列单独冗余，列表页不用解析 JSON。

## 4. 模型接入与提供方切换（MOCK / LLM）

模型连接信息**不写在配置文件里**：菜单「系统管理 → 模型配置」页按功能分别维护（当前功能项：`requirement-rubric` 规范需求评测），存 `ai_model_config` 表，**保存即生效、无需重启**。

- 接口地址（OpenAI 兼容，如 DeepSeek 官方 `https://api.deepseek.com`）、模型名（如 `deepseek-flash`，DeepSeek V4.1；另有 `deepseek-v4-pro`）、API Key、温度、**深度思考开关**、启用开关；
- API Key 只存本机库，接口与页面只回显掩码（`sk-••••3f2a`）；编辑时留空 = 保持原 Key；
- 页面有「测试连通」按钮：用输入框当前值发一次最小请求，成功显示延迟与模型回复，失败显示可读原因（如 401 key 无效）；
- 新增会调模型的功能时，在 `ModelFeature` 枚举加一项，配置页自动多一张卡片。
- **深度思考（`thinking_enabled`）**：DeepSeek V4.x 不传该参数时默认开启思考（effort=high），一个请求要多等几十秒到几分钟；关掉时请求体带 `thinking: {type: "disabled"}`，同样的活 15 个领域 AI 审计从「几十分钟」量级降到 42 秒。配置页可随时切换，库中为 `NULL/false` 一律视为关闭。

| 提供方 | 行为 | 用途 |
| --- | --- | --- |
| `MOCK` | 按 PRD 的 `##` 标题划领域、按操作动词抽检查点、按关键词判 pass/fail | 未配模型时跑通链路、演示、前端联调 |
| `LLM` | 调 `RubricAuthorAgent` / `RubricJudgeAgent` / `RubricReviewAgent`，带契约校验回灌重试；ChatClient 由 `ModelClientFactory` 按库中配置构建（`spring.ai.model.*=none` 关掉了自动配置） | 真实评测 |

**默认提供方**：新建任务不指定 `provider` 时，模型配置「已启用且四项齐全」走 `LLM`，否则走 `MOCK`。

**不静默降级**：任务选了 `LLM` 但模型未配置/未启用时，接口返回 400 + 可操作提示（`「规范需求评测」未配置可用模型：请到「系统管理 → 模型配置」填写接口地址、模型与 API Key 并启用`），任务标记 FAILED，绝不偷偷用演示数据冒充结果。任务上会记录 `provider`，界面用「演示数据 / 真实模型」标签区分。

> 前端调用规划 / 生成 / 校验 / 自审接口的单次超时放宽到 15 分钟（全局默认 15s 只够 CRUD）。模型调用本身不占数据库连接，所以等多久都不会影响页面其它请求。
> 后端单次请求读超时 5 分钟（`ModelClientFactory`），领域默认并发：生成要点 8、校验 6、自审复用 8。

**模型输出解析**：不用 Spring AI 的 `entity()`（严格反序列化会被一个多余字段或「字符串写成数组」整份判死），统一走 `LlmJson`：忽略未知字段、`suggestedText` 之类字符串字段被写成数组时按换行拼接、剥掉 ```json 围栏；解析失败按契约错误回灌重试，不直接 500。

**耗时日志**：`plan / author / judge / review` 都会在日志里打出「总耗时 + 每个领域耗时」（`任务 1 AI 审计完成：15 个领域（并发 8），耗时 42s`），下次再慢直接看 `/tmp/backend.log` 定位是慢在单领域还是并发/限流。

## 5. 前端

页面：`frontend/src/views/eval/RequirementEvalView.vue`（菜单「质量评测 → 规范需求评测」）

- 任务列表：状态、提供方、PRD 行数、领域数、要点数、通过率、说明；
- 新建任务弹窗 / 校验候选弹窗：既有正文文本框，也有「上传文件」按钮（`.md` / `.txt` / `.docx` / `.pdf`，≤20MB）。解析在服务端 `POST /parse-file` 做（docx 按段落 + 表格行还原成 `单元格 | 单元格`，pdf 按版面顺序抽文本），结果回填文本框、文件名自动带出，用户可预览修改后再提交；上传本身不落库；
- 三个动作按钮按权限码显示（`规划领域 / 生成要点 / 校验候选`）；
- 详情抽屉：按领域折叠，表格列出检查点（ID / 标题 / 审查标准六维度 / 来源锚点 / 校验结论与说明），默认展开第一个领域。

## 6. 已验证

| 场景 | 结果 |
| --- | --- |
| MOCK 全链路（API） | CREATED → PLANNED(3 领域) → RUBRIC_READY(9 要点) → JUDGED(6 pass / 3 fail, 66.7%) |
| MOCK 全链路（浏览器） | 新建 → 规划 → 生成 → 校验 → 详情抽屉渲染检查点与 pass/fail，无 JS 报错、无 4xx |
| LLM 未启用 | 400 + 提示语，任务落 FAILED 且 message 保留原因 |
| 上传解析（API） | 同一份 EHS spec.md：`.md` 2972 行 / 102900 字，`textutil` 转出的 `.docx` 解析结果完全一致，`.pdf` 2897 行 / 102798 字；`.xlsx` 返回 400「不支持的文件类型」；无 token 401 |
| 上传解析（浏览器） | 新建弹窗上传 spec.md → 文件名/正文自动填入（2972 行）→ 创建成功；校验候选弹窗上传 test-prd.docx → 候选正文自动填入 |
| 权限 | 无 token 401；新权限码 `eval:*`（含 `edit`）已随权限树下发，ADMIN 自动获得 |
| 人工编辑（API） | 改标题/删条目/加条目后 `checkpointCount` 重算、报告清空、状态回 `RUBRIC_READY`；非法锚点被 400 拦下 |
| 人工编辑（浏览器） | 弹窗改 2 条 + 加 1 条 → 保存成功 → 抽屉刷新为 3 条、校验列「未校验」，无 4xx/JS 报错 |
| AI 自审（API） | 4 条检查点 → REVISE + 4 条意见；任务状态保持 `RUBRIC_READY`、要点数不变 |
| AI 自审（浏览器） | 抽屉显示「自审 REVISE」+ 意见卡（严重度/问题/建议/依据）；点「采纳」→ 编辑弹窗预填约束字段 → 保存生效；点「忽略」→ 条目置灰 |
| 自审后重跑 | 补上约束后再自审 → 该领域变 `PASS`、零意见（说明意见与要点状态一致，不是固定输出） |
| 单测 | `mvn test` 19 项通过（含自审契约 5 项、文档解析 3 项、模型配置 2 项）；前端 `npm run build` 通过 |
| 模型长调用不堵库 | 真实模型 `plan` 执行期间并发查列表 / 查详情均 200（约 10~20ms），不再 10s 超时 500；重复点 `plan` 返回 400 互斥提示；`author` 2 领域并行 10.8s 产出 8 条要点 |
| 深度思考开关 | 关闭后真实模型 AI 审计任务 1（15 领域、468 要点、并发 8）42s 返回 200，15/15 领域给出意见，任务状态与要点数不变；小任务 author 1 领域 4s |
| 模型 JSON 容错 | 模型输出含未知字段 `suggestedFieldNote` / `suggestedText` 为数组 / 带 ```json 围栏 均可解析（`LlmJsonTest` 4 项） |

## 7. 下一步

1. 接真实模型跑一份 PRD，对比 `sdd-benchmark` 的 EHS 案例（189 条）看覆盖率；
2. 编辑留痕：记录谁在什么时候改了哪条要点、采纳了哪条自审意见（当前只记在任务 message 上）；
3. 自审意见状态持久化（当前「忽略」只在前端置灰，刷新后回到未处理）。
