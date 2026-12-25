# 变更验收用例（acceptance-case-writer → 平台 Agent）

把本机 skill `~/.claude/skills/acceptance-case-writer` 对接到平台。实现方式与
[test-case-generation.md](test-case-generation.md) 完全同构——**不执行 skill 脚本**，而是
「Prompt 资产 + 两阶段 Agent + 确定性 Validator + 编排/接口/页面 + 导出 cases.md」，
只是输入从需求文档换成**变更说明 / Spec**，阶段 1 的产物从「需求点 RP-x」换成「验收点 AP-x」。

## 1. skill 到平台的映射

| skill 里的东西 | 平台里的对应物 |
| --- | --- |
| `SKILL.md` 流程与规则 | `resources/prompts/acceptance-case/{points,cases}-{system,user}.md`（`PromptTemplate` root=`acceptance-case`） |
| 阶段 1 拆验收点清单 | `AcceptanceWriterAgent.plan()` → `PointPlan`（modules 对照表 + points，ID 形如 `AP-1`） |
| 阶段 2 按模块写验收用例 | `AcceptanceWriterAgent.cases()`，按模块并行（`app.agent.acceptance-case.concurrency`，默认 6） |
| `scripts/check_cases.py` 机判规则 | 复用 `TestCaseValidator`：六列必填、编号格式/唯一、标题 bigram 相似度 ≥ 0.6 判重、期望模糊词、步骤动作动词、pointId 真实存在、【推断】标注 |
| 输出 `cases.md` 6 列表格 | 复用 `TestCaseMarkdownExporter.toMarkdown(title, provider, plan, set, "验收点清单", "验收点")`；表头 `| 编号 | 标题 | 优先级 | 前置 | 步骤 | 期望 |`，分隔行 `|---|---|---|---|---|---|`，末尾有推断项时追加 `## 推断项` |
| 「待确认」/ 冲突处理 | 写进 prompt 规则：含糊或互相冲突的描述标「待确认：…」并列出原文，不替用户选；其余不受影响的验收点照常出用例 |

> 两份 skill 的校验脚本只有注释不同，所以**校验规则只有一份代码**（`TestCaseValidator`），
> 差异只体现在两处参数：编号前缀 `AP` 与名词「验收点」（`validatePoints(plan, "AP", "验收点")`）。

## 2. 两阶段 Agent

`agent/acceptance/service/AcceptanceWriterAgent`

1. **plan(taskTitle, changeText)**：渲染 `points-user`（变量 `{{taskTitle}}` / `{{changeText}}`），
   要求模型先给 `modules` 对照表，再给 `points`（`AP-x` + 模块 + 一句话 + 来源原文）。
   `LlmJson` 容错解析 → `validatePoints(plan, "AP", "验收点")`，失败回灌重试
   （`app.agent.acceptance-case.max-retries`，默认 3）；连续失败抛 `AgentContractException`（400 + 原因）。
2. **cases(taskTitle, changeText, plan)**：按「有验收点的模块」切分并行，每模块一次独立调用
   （传本模块验收点 + 全量模块缩写对照表 + 变更说明原文）。模块内回填 module、补编号、统一【推断】前缀，
   校验 `validateCases` + 编号前缀 `TC-<abbr>-`；合并后再整体校验一次。

Prompt 里专门强化了两条 skill 经验：
- 标题唯一性正反例（`验证码过期后提交提示已过期` 与 `…并禁止登录` 算重复；`60 秒内再次点击无响应` 与 `当日第 11 次提示上限` 不算）；
- 期望必须可观察（页面提示「…」/ 按钮可点击 / 显示倒计时），禁止「操作成功」「发送成功」这类模糊期望；
- 数值、时限、次数、文案、失败分支不许遗漏（变更说明里最容易被漏掉的就是这些）。

## 3. 数据模型

`acceptance_task`（`AcceptanceTask`）：title / status / provider / change_text / change_file_name /
module_count / point_count / case_count / **points_json** / **cases_json** / message / created_by / 时间戳。

状态机 `AcceptanceStatus`：`CREATED → POINTS_READY → CASES_READY`，任一步失败 `FAILED`（保留中间产物）。

## 4. 接口

前缀 `/api/eval/acceptance`，权限码 `eval:acceptance`（查看/导出）/ `:create` / `:run` / `:delete`。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/eval/acceptance?page=&size=` | 分页列表 |
| GET | `/api/eval/acceptance/{id}` | 详情：变更说明 + modules + points + cases |
| POST | `/api/eval/acceptance[?provider=LLM|MOCK]` | 新建任务；不传 provider 时已启用模型走 LLM，否则 MOCK |
| POST | `/api/eval/acceptance/parse-file` | 上传变更说明文件解析（复用 `DocumentTextExtractor`） |
| POST | `/api/eval/acceptance/{id}/plan` | 阶段 1：拆分验收点（覆盖旧清单与用例） |
| POST | `/api/eval/acceptance/{id}/author` | 阶段 2：生成验收用例 |
| GET | `/api/eval/acceptance/{id}/export` | 导出 cases.md（文件名后缀 `-验收用例.md`，返回 `{ fileName, content }`） |
| DELETE | `/api/eval/acceptance/{id}` | 删除（执行中禁止） |

编排层 `AcceptanceService` 与 `TestCaseService` 同构：模型调用不包事务、「短读 → 事务外调模型 →
`TransactionTemplate` 短事务落库」；`running` map 任务互斥；`AcceptanceFailureRecorder` 用
`REQUIRES_NEW` 记 FAILED；业务校验类错误不标 FAILED 可直接重试。

## 5. 模型配置

`ModelFeature.ACCEPTANCE_CASE_WRITER`（code `acceptance-case-writer`，标题「变更验收用例」）：
模型配置页自动多出一张卡片，独立维护 baseUrl / 模型 / API Key / 深度思考 / 启用开关。

## 6. 前端

`views/eval/AcceptanceCaseView.vue`（菜单「质量评测 → 变更验收用例」，`/eval/acceptance`）：
列表 + 新建弹窗（变更说明上传/粘贴）+ 详情抽屉（验收用例 / 验收点清单 / 变更说明），
行内动作「拆分验收点 / 生成验收用例 / 详情 / 导出 cases.md / 删除」，权限码 `eval:acceptance*`。

## 7. MOCK 提供方

`MockAcceptanceProvider`：把变更说明按行/句拆成最多 6 条验收点（`AP-1..`），按关键词映射模块与缩写
（验证码/登录→LOGIN、注册→REG、上传→UPLOAD、购物车/运费→CART、订单→ORDER、优惠券→CPN、支付→PAY，
否则「变更内容 / CHG」），用例生成直接委派 `MockCaseProvider`，任务标 provider=MOCK。

## 8. 已验证（2026-12-17）

- `mvn -o test`：31 项全绿（`TestCaseValidatorTest` 8 项，新增 AP 前缀 / 验收点措辞用例）。
- MOCK 全链路：新建 → plan（5 个验收点 / 1 模块）→ author（5 条）→ 导出，`check_cases.py` 通过。
- 真实模型（deepseek-flash，关闭深度思考），输入 skill `evals[0]` 的「登录页短信验证码 60 秒后可重新发送」变更说明：
  plan 3.5s / 9 个验收点（模块 短信验证码登录 = SMSLOGIN）；author 10.6s / 10 条验收用例
  （覆盖 5 分钟有效期、60 秒重发、当日 10 次上限、发送失败可立即重试的正常/边界/异常），
  导出 `cases.md` 过 `check_cases.py`（0 问题）。
- 页面（Playwright）：菜单入口 → 新建 → 拆分验收点 → 生成验收用例（真实模型）→ 详情抽屉（验收用例 / 验收点清单 / 变更说明）→ 删除，
  无 4xx / JS 报错；`npm run build` 通过。

## 9. 已知边界

- `check_cases.py` 的「待确认」小节只能靠 prompt 约束模型输出；本轮真实模型输入没有冲突条款，
  所以导出里没有「待确认」（校验脚本视为信息项，不算错）。
- MOCK 场景是通用的 8 组模板，只保证链路通与契约过，不代表验收口径。

## 10. 下一步

- ③ 用例执行（test-case-runner）：已完成，见 [test-case-execution.md](test-case-execution.md)；本模块导出的 cases.md 可直接作为它的输入。
