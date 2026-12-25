# 测试用例生成（test-case-writer → 平台 Agent）

把本机 skill `~/.claude/skills/test-case-writer` 的三段流程对接到平台：**不直接执行 skill 脚本**，
而是拆成「Prompt 资产 + 两阶段 Agent + 确定性 Validator + 编排/接口/页面 + 导出 cases.md」，
与规范需求评测（requirement-rubric）共用同一套模型配置、事务边界与互斥机制。

## 1. skill 到平台的映射

| skill 里的东西 | 平台里的对应物 |
| --- | --- |
| `SKILL.md` 流程与规则 | `resources/prompts/test-case/{points,cases}-{system,user}.md`（Prompt 模板，`PromptTemplate` 按 root=`test-case` 加载） |
| 阶段 1 拆需求点清单 | `TestCaseWriterAgent.plan()` → `PointPlan`（modules 对照表 + points，ID 形如 `RP-1`） |
| 阶段 2 按模块写用例 | `TestCaseWriterAgent.cases()`，按模块并行（`app.agent.test-case.concurrency`，默认 6） |
| `scripts/check_cases.py` 机判规则 | `TestCaseValidator`：六列必填、编号格式/唯一、标题 bigram 相似度 ≥ 0.6 判重、期望模糊词、步骤动作动词、pointId 真实存在、【推断】标注 |
| 输出 `cases.md` 6 列表格 | `TestCaseMarkdownExporter`：表头固定 `| 编号 | 标题 | 优先级 | 前置 | 步骤 | 期望 |`，步骤用 ` → ` 连接，分隔行 `|---|---|---|---|---|---|`（与 check_cases.py 解析口径一致） |
| `evals/` | `TestCaseValidatorTest`（7 项）+ 真实模型小需求端到端验证 |

## 2. 两阶段 Agent

`agent/testcase/service/TestCaseWriterAgent`

1. **plan(taskTitle, requirementText)**：要求模型先输出 `modules`（模块名 → 缩写，2~8 位大写字母/数字）
   再输出 `points`（`RP-x` + 模块 + 一句话 + 来源原文，不许编造，含糊处写「待确认：…」）。
   输出用 `LlmJson` 容错解析，过 `TestCaseValidator.validatePoints`；失败把错误原文回灌重试
   （`app.agent.test-case.max-retries`，默认 3 次）。
2. **cases(taskTitle, requirementText, plan)**：按「有需求点的模块」切分，线程池并行，每个模块一次独立调用
   （只传本模块需求点 + 全量模块缩写对照表 + 需求原文）。模块内规范化回填 module、统一【推断】前缀并校验
   编号前缀 `TC-<abbr>-`；合并后再整体过一次 `validateCases`。失败同样回灌重试。
3. 契约连续失败抛 `RubricAuthorAgent.AgentContractException`，`GlobalExceptionHandler` 返回 400 + 具体原因
   （不再笼统 500），同时 `CaseFailureRecorder` 独立事务把任务标 FAILED 并保留原因。

## 3. 数据模型

`test_case_task`（`TestCaseTask`）：title / status / provider / requirement_text / requirement_file_name /
module_count / point_count / case_count / **staged_case_count** / **points_json** / **cases_json** / **staged_cases_json** / **topology_json** / message / created_by / 时间戳。
`cases_json` + `case_count` 是**已入库持久态**用例；`staged_cases_json` + `staged_case_count` 是**暂存待确认**用例（生成只写暂存区，不碰已入库数据）。
`topology_json` 存 `ModuleTopology`（`nodes`: 模块 + 缩写 + 职责摘要 + 需求点数；`edges`: from → to + 类型 + 原因），随 `plan` 自动生成，也可单独重算。
`points_json` 的 `modules[]` 为 `PointPlan.ModuleLegend(module, abbr, domain)`：`domain` 是所属业务领域大块（三层拆分：业务领域 → 小模块 → 需求点）；旧任务没有 `domain` 时读作「未分领域」，不阻断展示与用例生成。

状态机：`CREATED → POINTS_READY → CASES_STAGED（用例暂存待确认）→ CASES_READY（确认入库，持久态）`，
丢弃暂存回到 `CASES_READY`（已有持久用例）或 `POINTS_READY`；任一步失败 `FAILED`（保留中间产物）。详见 §8.9。
需求点与用例直接以 JSON 存本表（SQLite TEXT），详情与导出只查一行。

## 4. 接口

前缀 `/api/eval/testcase`，权限码 `eval:testcase`（查看/导出）/ `:create` / `:run` / `:delete`。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/eval/testcase?page=&size=` | 分页列表 |
| GET | `/api/eval/testcase/{id}` | 详情：需求原文 + modules + points + cases（持久态）+ stagedCases（暂存）+ topology + logs |
| POST | `/api/eval/testcase[?provider=LLM|MOCK]` | 新建任务；不传 provider 时已启用模型走 LLM，否则 MOCK |
| POST | `/api/eval/testcase/parse-file` | 上传需求文件解析（复用 `DocumentTextExtractor`：md/txt/docx/pdf） |
| POST | `/api/eval/testcase/{id}/plan` | 阶段 1：拆分需求点（覆盖旧清单与用例） |
| POST | `/api/eval/testcase/{id}/author` | 阶段 2：生成测试用例（只写暂存区，状态 → `CASES_STAGED`，不覆盖已入库用例） |
| POST | `/api/eval/testcase/{id}/confirm-cases` | 确认入库：暂存 → 持久态（`cases_json`/`case_count`），状态 → `CASES_READY`，清空暂存 |
| POST | `/api/eval/testcase/{id}/discard-staged` | 丢弃暂存：只清暂存区，保留已入库用例；状态回 `CASES_READY` 或 `POINTS_READY` |
| POST | `/api/eval/testcase/{id}/topology` | 重新分析模块职责摘要 + 依赖拓扑（不改任务状态，记 TOPOLOGY 操作记录） |
| GET | `/api/eval/testcase/{id}/export` | 导出 cases.md（返回 `{ fileName, content }`）；有暂存待确认时不可导出，需先确认入库或丢弃暂存 |
| DELETE | `/api/eval/testcase/{id}` | 删除（执行中禁止） |

编排层 `TestCaseService` 与 `EvaluationService` 同构：
**模型调用不包事务**（SQLite 连接池只有 1 个连接）→ 「短读 → 事务外调模型 → `TransactionTemplate` 短事务落库」；
`running` map 做任务级互斥；`CaseFailureRecorder` 用 `REQUIRES_NEW` 记录 FAILED；
业务校验类错误（未配置模型、正在执行、状态不允许）不标 FAILED，可直接重试。

## 5. 模型配置

`ModelFeature.TEST_CASE_WRITER`（code `test-case-writer`，标题「测试用例生成」）：
模型配置页自动多出一张卡片，独立维护接口地址 / 模型 / API Key / 深度思考 / 启用开关；
未配置或未启用时 Agent 抛可读中文报错指向配置页，绝不静默降级成演示数据。

## 6. 前端

`views/eval/TestCaseView.vue`（菜单「质量评测 → 测试用例生成」，`/eval/testcase`）：

- 列表：状态（用例待确认 / 用例已入库）/ 提供方 / 需求行数 / 模块 / 需求点 / 用例（已入库条数 + `+N 暂存` 标签）/ 说明，
  行内动作「拆分需求点 / 生成用例 / 确认入库（仅暂存待确认时显示）/ 详情 / 导出 cases.md（暂存期间禁用）/ 删除」，
  耗时动作带按钮 loading + 全局 busy 提示条；
- 新建弹窗：任务名 + 需求文件上传（解析回填）+ 需求正文；
- 详情页（独立页面 `/eval/testcase/:id`，`TestCaseDetailView.vue`）：
  「操作记录 / 测试用例 / 模块汇总 / 依赖拓扑 / 需求原文」五个 tab；有需求点时默认进「模块汇总」。
  暂存待确认时：头部统计「已入库用例 N / 暂存待确认 M」、黄色暂存提示条（说明本次生成未入库、确认后持久并可导出、重新生成只覆盖暂存）、
  按钮「生成用例」变「重新生成用例」并出现「确认入库 / 丢弃暂存」，隐藏「导出 cases.md」；「测试用例」页签标签带「暂存」并预览暂存内容（三视图/模块汇总同样用暂存数据）；
  测试用例（`CaseWorkbenchPanel.vue` + `CaseDetailPanel.vue` + `CaseMindmapGraph.vue`）是分组 / 平铺 / 脑图三视图工作台，
  左侧列表或脑图 + 右侧用例详情（**点击用例后才出现**，可关闭；详见 §8.7）；
  模块汇总（`ModuleSummaryPanel.vue` + `ModulePointMindmap.vue`）默认脑图视图「业务领域 → 小模块 → 需求点」，点击模块画依赖弧线并在右侧看职责/关联模块/需求点；
  可切列表视图（按业务领域分组卡片，搜索/展开收起/依赖 chips 点击跳拓扑）；
  依赖拓扑（`ModuleTopologyGraph.vue`）是纯 SVG 分层有向图（无额外 npm 依赖），支持缩放/拖动/适应画布/双击放大定位，
  点击节点在右侧看职责摘要与上下游依赖原因。

## 7. MOCK 提供方

`MockCaseProvider`：按 Markdown 二/三级标题拆模块（关键词映射缩写 LOGIN / ORDER / …，否则 M1/M2），
正文行摘需求点，再用 8 组固定场景铺用例，用于没有模型网关时走通全链路（任务标记 provider=MOCK）。

## 8. 已验证（2026-12-17）

- `mvn -o test`：30 项全绿（`TestCaseValidatorTest` 7 项）。
- MOCK 全链路：新建 → plan（2 模块 / 4 需求点）→ author（4 条）→ 导出，`check_cases.py` 通过。
- 真实模型（deepseek-flash，关闭深度思考）小需求「优惠券」：plan 1.8s / 6 个需求点 / 2 模块；
  author 6.2s / 11 条用例（P0/P1/P2，3 条【推断】），导出 `cases.md` 过 `check_cases.py`（0 问题）。
- 页面（Playwright）：菜单入口、列表、新建弹窗 → 拆分 → 生成 → 详情抽屉（用例/需求点/原文）→ 删除，无 4xx / JS 报错；
  `npm run build` 通过。

## 8.5 超长需求分段拆分（2026-12-17）

**问题**：「省担保项目」需求 4239 行 / 199,975 字，一次性交给模型拆需求点，输出 JSON 超过模型输出上限被截断
（`Unexpected end-of-input: expected close marker for Array`），契约重试也救不回来；生成用例阶段每个模块都塞全量原文同样有上下文超限风险。

**做法（配置项在 `app.agent.test-case`）**：

| 配置 | 默认 | 作用 |
| --- | --- | --- |
| `chunk-threshold` | 8000 | 需求原文超过该字数才启用分段（<= 0 关闭） |
| `chunk-max-chars` | 6000 | 每段目标最大字数 |

1. **切分**（`agent/requirement/support/RequirementSplitter`）：按 markdown 标题（`#{1,4}`）切节，超长单节按行切片
   （单行超长硬切、标题追加「（续 k）」），再贪心打包成不超过 `chunk-max-chars` 的段；`chunk.content` 是原文连续子串，顺序拼接即原文，无标题文本回退按行切、标题为「（前言）」/「片段 N」。
2. **分段拆点**（`TestCaseWriterAgent.planChunked`）：每段复用 `points-chunk-system/user` 提示词独立拆需求点
   （编号允许从 RP-1 起、sourceQuote 必须摘录本段原文），按 `concurrency` 并行；每段单独过契约校验与回灌重试，失败信息带段号与段标题。
3. **合并**（`agent/testcase/support/PlanMerger`）：模块同名去重（保留首次缩写）、不同模块缩写撞车自动改名（`SYS` → `SYS2`）、
   按段顺序全局重排 `RP-n`、同模块同 summary 去重；`sanitize` 兜底处理模型输出瑕疵（缩写超 8 位截断、非字母开头/非法字符修正、字段去空白），合并结果再过一次 `validatePoints` 终检。
4. **生成用例阶段只喂相关片段**（`requirementForModule`）：按该模块需求点的 `sourceQuote` 命中哪段挑段，未命中回退按模块名匹配标题/正文，
   仍空取第 0 段；单模块最多 6 段（超出注明截取），片段带「## 片段 k / N：标题」标注。短需求保持全文不变。
5. **附带加固**：
   - `LlmJson.escapeControlCharsInStrings`：模型从需求表格摘录的 sourceQuote 里若有裸 tab/换行（`CTRL-CHAR, code 9`），解析前自动转义；
   - `points-chunk-system.md` 带 JSON 结构示例（避免首轮把 `modules` 写成键值对白跑一次重试）；
   - `cases-system.md` 明确列出「模糊词清单 + 允许的动作动词表」，并说明不要用「悬停/保持/统计/比较」这类不在表里的词开头。

**已验证（2026-12-17）**：

- 单测：`RequirementSplitterTest`（6 项）/ `PlanMergerTest`（5 项）/ `LlmJsonTest` 新增控制字符转义项，`mvn -o test` 全绿。
- 合成需求 13,751 字（5 章 × 19 条功能点）→ 3 段并行 → 5 模块 / 95 需求点（6.2s）→ 132 条用例（52.9s）→ 导出 `分段验证-长需求-测试用例.md`，
  `check_cases.py` 通过；任务详情页操作记录 3 条（CREATE / PLAN / AUTHOR 均 SUCCESS），Playwright 走查无 4xx / JS 报错。
- 真实任务「省担保项目」199,975 字 → 40 段并行 → 214 模块 / 1486 需求点（62.6s，状态 `POINTS_READY`）；
  期间修复了两个真实长文才会暴露的模型输出瑕疵：sourceQuote 里的 tab（CTRL-CHAR 9）与 9~10 位超长模块缩写（`SHAREDTBL`）。
  操作记录里同时保留了之前的 2 条 PLAN 失败记录（第 17/40 段、第 32/40 段）与本次成功记录。

**生成用例阶段的分批与标题防雷（2026-12-18 追加）**：

超大需求拆出 1486 个需求点后，单模块最多有 44 个需求点（如「反担保管理」「授信管理」36 个），原先把整个模块一次丢给模型生成用例，
出现两类失败：输出 JSON 被截断（`Unexpected end-of-input`）、一次产出的 30~50 条用例标题雷同（bigram 相似度 ≥ 60% 连续 3 次重试都改不掉）。
处理：

- **按批生成**：`app.agent.test-case.case-batch-points`（默认 12）——模块需求点超过该数时按批顺序调用模型，
  批间把已生成标题通过 `cases-user` 的 `{{existingTitles}}` 带给下一批；每批拿「已累积用例 + 本批」整体过 `validateCases`（含跨批标题相似度），
  用例编号由服务端统一按 `TC-<缩写>-001…` 连续分配，失败信息带「模块 + 第 i/n 批」；
- **报错更可改**：标题相似度报错带上两条标题原文（`TC-X-017「标题A」与 TC-X-026「标题B」…`），
  `feedback` 按错误类型追加针对性指引（标题相似度：改写成不同动词 + 不同验证对象，本质相同则合并；动作动词：给出允许动词表并点名「找到/展开/拖动/使用/登录/保持」等必须改写）。
- **标题相似度定向改写 + 确定性兜底**（真实任务「反担保管理」4 批 / 「授信管理」3 批 仍改不动时追加）：
  - 重试耗尽且错误只有「标题相似度」（含校验器末尾的「……另有 N 个问题」汇总行）时，不再整批重来：
    先让模型只改冲突用例的标题（`titles-repair-system/user` + `TitleFixSet`，最多 `TITLE_REPAIR_ROUNDS=2` 轮，只改本批里冲突的 id）；
  - 仍冲突则 `disambiguateTitles` 确定性兜底：给冲突标题追加区分后缀，优先用需求点摘要/原文摘录，
    后缀必须带本用例独有的编号（`TC-X-001·RP-12`），否则两条用例摘要也雷同时追加相同文字反而会把相似度顶高；循环直到相似度 < 60%，
    最后再过一次全量 `validateCases`（失败会 `warn` 打印残余错误）；
  - **步骤动词确定性修复**（`fixStepVerbs`）：校验器只认动词表原词（与 `check_cases.py` 一致），模型反复写「填写/录入/触发/断开/保持为空」
    或纯名词短句（如「其余必填项」）时，`normalize` 阶段按同一分隔符逐句把同义词换成表内动词（填写/录入→输入、触发→点击、断开→关闭、
    保持为空→观察…为空），仍无动词的句子补「查看：」前缀兜底，避免这类问题把错误类型搅混、连标题修复都进不去。
- **其他确定性兜底**（都在 `normalize`，不额外调模型）：期望里的模糊词按清单替换成可观察结果（「无异常」→「页面无报错提示」、「提交成功」→「页面出现提交完成提示」等，带「页面/跳转」的「登录成功」保持不动）；
  pointId 写成清单里不存在的编号时按标题与本批需求点摘要的相似度挑最近的一个；priority 非法/为空默认 P1；precondition 为空补「系统已登录并处于对应功能页面」；标题为空补「验证需求点 RP-x 的场景」。
- **跨模块标题雷同**：模块内校验都通过、合并后整表 `validateCases` 若只剩标题相似度，用同一套 `disambiguateTitles` 全局区分一次再终检（`log.warn`「合并后的用例存在跨模块标题雷同…」）。
- **模型调用韧性**：`casesOfBatch` 里把模型/网络异常（读超时、连接断开等）当作一次可重试失败，不再直接抛 500 中断整个任务；
  `ModelConfigService.chatClient` 给测试用例生成/变更验收设 90s 读超时（其余功能仍 5 分钟），卡死的请求更快失败重试；标题相似度只剩这一种错误时，模型只试一次就转定向修复，省 2 次整批调用。
- **性能**：`TestCaseValidator.checkDuplicateTitles` 预先算好每条标题的 bigram 集合（原来每对都重算），3693 条用例的终检从数分钟降到秒级；`MAX_CHUNKS_PER_MODULE` 从 6 降到 4，控制单模块原文体积。
- 验证：合成长需求 5 模块 × 19 需求点 → 每模块分 2 批 → 140 条用例（32.1s），导出过 `check_cases.py`；单测全绿（55 项，含 `TestCaseWriterAgentTest` 步骤动词/模糊词改写 4 项）。
- **真实任务验证（2026-12-18）**：任务「省担保项目」点击「生成用例」→ `CASES_READY`，214 模块 / 1486 需求点 → **3693 条用例**（821s ≈ 13.7 分钟，其中最后约 4 分钟是优化前的 O(n²) 终检；当时生成即入库，现改为先生成到暂存、确认后入库，见 §8.9）；
  导出 `省担保项目-测试用例.md`（约 100 万字符）过 `check_cases.py`：「共检查 3693 条用例，六列齐全 / 编号唯一 / 无重复标题 / 期望不模糊 / 步骤规范，结论：通过」。
  期间定向改写 47 次、确定性后缀兜底 18 个模块、无网络/契约失败；详情页「测试用例（3693）」「操作记录（13）」（含本次 AUTHOR SUCCESS 与之前 7 次 AUTHOR FAILED 记录）渲染正常、无 4xx/JS 报错。

**已知边界**：

- 各段独立识别模块，超长文档跨段模块命名可能不统一（本次 40 段产出 214 个模块，平均 7 个需求点/模块），
  后续生成用例会按模块并行调用较多次模型；如需收敛可在合并阶段做模块名归一（如去「模块/管理」后缀再聚类）。
- ② 变更验收（`AcceptanceWriterAgent`）尚未接同样的分段逻辑；其变更说明通常较短，后续可复用 `RequirementSplitter` + 合并器（`AP` 前缀）。

## 8.6 按模块汇总 + 依赖关系拓扑（2026-12-18）

用户反馈详情页 1486 行扁平需求点清单没有可看性，要求「按模块汇总 + 依赖关系关联拓扑图」。实现：

- **数据**：`test_case_task.topology_json`（`ModuleTopology`）；`TestCaseTaskDetailVO` 多返回 `topology`；操作日志新增动作 `TOPOLOGY`（「分析依赖关系」）。
- **模型分析**（`TestCaseWriterAgent.topology` + `prompts/test-case/topology-system.md` / `topology-user.md`）：
  把模块按 30 个/批并行调模型（`TOPOLOGY_BATCH_MODULES`，每模块抽样最多 6 个需求点摘要），
  模型为每个模块输出 15~40 字职责摘要，并输出依赖边 `{from, to, type, reason}`；
  **边方向约定**：`from → to` 表示 from 是前置/被依赖模块、to 依赖 from（测试顺序先 from 后 to）；
  type 五选一：数据依赖 / 流程前置 / 权限依赖 / 通知依赖 / 基础支撑（未知归「关联依赖」）；每模块最多 5 条入边、总计 600 条。
- **确定性清洗与兜底**（`ModuleTopologyBuilder`）：节点按需求点清单顺序全量输出，模型没给的摘要用前 2 个需求点摘要拼；
  边清洗掉未知模块、自环、重复，按关键词归一化类型，reason 为空补「「to」依赖「from」」；
  模型没给出任何有效边（或调用失败）时用启发式引用依赖兜底：模块 M 的需求点摘要/原文里提到模块 N 的名字就加边 `N → M`（类型「引用依赖」）。
- **接入流程**：`plan` 拆点成功后自动调 `safeTopology` 并落库（失败不打断拆点，退回确定性兜底）；详情页「依赖拓扑」tab 可点「分析依赖关系 / 重新分析依赖关系」（`POST /{id}/topology`）。
- **前端可视化**：`ModuleSummaryPanel.vue`（模块折叠卡片：缩写、需求点数、用例数、职责摘要、前置依赖/被依赖 chips、搜索、展开收起、
  命中搜索时自动展开并只列命中需求点）；`ModuleTopologyGraph.vue`（纯 SVG：Kahn 拓扑分层 + 重心排序，左→右即前置→依赖；
  按边类型着色 + 箭头 marker；滚轮缩放、拖拽平移、适应画布、放大缩小、双击节点定位；点击节点高亮相邻边并在右侧展示职责摘要、
  前置依赖、被依赖及每条原因；无依赖边的孤立模块单独列成 chips；悬停连线显示原因）；`TestCaseDetailView.vue` 用「模块汇总」「依赖拓扑」两个 tab 取代原扁平「需求点清单」。
- **验证**：单测新增 `ModuleTopologyBuilderTest`（4 项，覆盖模型摘要与兜底摘要、边清洗/去自环/去重/类型归一、启发式引用依赖），后端单测全绿；
  真实任务「省担保项目」调 `POST /api/eval/testcase/1/topology`（28.6s）→ 214 个模块全部有职责摘要、217 条依赖边
  （数据依赖 79 / 流程前置 68 / 基础支撑 52 / 权限依赖 15 / 通知依赖 3）；Playwright 走查详情页：默认进「模块汇总（214）」，
  搜索「授信」命中 61 个模块，点依赖 chip 跳「依赖拓扑（217）」并定位节点，图中 146 个有依赖的模块 + 68 个孤立模块 chips，
  无 4xx/JS 报错。

**已知边界**：分段拆点后模块较细（本次 214 个），孤立模块较多（68 个）；全图适屏时缩放比例约 0.32，需要放大/双击查看细节。

## 8.7 用例工作台三视图（2026-12-18，借鉴 TestFlow AI）

参考内部 TestFlow AI 平台用例页（左侧分组树/平铺列表/脑图 + 右侧常驻详情面板），把「测试用例」tab 从单张明细表改成三视图工作台，
并把上一版并入测试用例 tab 的依赖拓扑恢复成独立 tab：

- **布局**：`CaseWorkbenchPanel.vue` 工具栏含视图切换（分组 / 平铺 / 脑图三个图标按钮，带 aria-label 便于走查）、统计条
  （用例总数 | 模块数 · P0/P1/P2，筛选时追加「筛选后 N 条」）、搜索框（编号/标题/步骤/预期/需求点/模块）与 P0/P1/P2 chips + 清空筛选；
  左侧列表/脑图 + 右侧常驻 420px 用例详情（`CaseDetailPanel.vue`：标题与序号导航、前置条件灰框、带序号步骤、绿色预期框、对应需求点，可收起成 30px 竖条）。
  三个视图共享同一份筛选结果与选中用例。
- **分组视图**（默认）：模块（模块名/缩写/用例数/P0-P1-P2 统计）→ 需求点（RP-x/摘要/用例数）→ 用例卡片折叠树，
  工具栏「展开全部 / 收起到模块」；首次进入默认展开第一个模块的第一个需求点；上限 300 条，超出给「加载更多」行。
- **平铺视图**：不分组扁平列表，每行「优先级 + 标题」/「模块 / 需求点路径 + 步数 + 编号」/「预期两行截断」；同样 300 条 + 加载更多。
- **脑图视图**（`CaseMindmapGraph.vue`，纯 SVG，无新 npm 依赖）：层级树「全部用例（深色根节点）→ 模块 → 需求点 → 用例」+ 三次贝塞尔连线；
  折叠节点右侧显示 `+N 点` / `+N 条`；点模块/需求点展开或收起并自动居中；点用例节点联动右侧详情并高亮 根→用例 链路；
  工具栏「展开全部 / 收起到模块 / 适应视图 / 全屏（Esc 退出）」，左下竖排缩放按钮，右下 canvas 小地图（按层级着色 + 白色视口框）。
- **大图保护**：脑图最多渲染 2500 个节点（超出显示提示条）；待展开用例总数超过 400 时「展开全部」只展开到需求点层级并提示
  「点击某个需求点可展开它的用例」；取景 `autoFrame`——整图缩到 0.45 以下时不硬塞全貌，而以 0.85 比例聚焦根节点附近，
  点「适应视图」才显示全貌（scale < 0.4 时画布底部提示「节点较多，当前为全貌视图」）；进入/退出筛选自动清空手动展开状态并展开到命中用例。
- **依赖拓扑**恢复为独立 tab（模块汇总的依赖 chip 点击跳到「依赖拓扑」并定位节点），tab 顺序：操作记录 / 测试用例 / 模块汇总 / 依赖拓扑 / 需求原文。
- **验证**：`npm run build`（vue-tsc + vite）通过；Playwright 走查真实任务 1（214 模块 / 1486 需求点 / 3693 条用例）：
  分组视图 214 个模块行、首模块首需求点默认展开、点用例右侧详情联动、详情收起/展开；搜索「登录」筛选 3306 条、P0 筛选 1202 条、清空筛选恢复；
  平铺视图 300 行 + 加载更多、点第 3 行详情跟随；脑图初始 215 节点（根 + 214 模块，0.85 可读比例），点模块展开 3 个需求点、点需求点展开 4 条用例、
  点用例 selected=1 且链路高亮 3 条边、右侧详情对应；搜索「授信额度」筛选 155 条用例 / 260 节点；全屏 + Esc、缩放、小地图正常；
  模块汇总点 chip 跳依赖拓扑并选中模块；全程无 4xx / JS 报错。

## 8.8 业务领域三层拆分 + 需求点脑图 + 用例详情点击才出现（2026-12-18）

用户两点反馈：① 用例详情应「点击后才出现」，不是常驻；② 需求点拆分那边也要脑图，展示模块关联性，
且拆点顺序应为「先按业务领域大块划分，再拆分小模块、需求点」。

**后端：业务领域三层拆分（domain 贯穿全链路）**

- 数据模型：`PointPlan.ModuleLegend(module, abbr, domain)`（保留两参构造兼容旧数据）；`PointPlan.domainOf(module)` 空则返回「未分领域」，`domains()` 按模块顺序去重。
- 提示词（`prompts/test-case/points-system.md` / `points-chunk-system.md` / `points-user.md` / `points-chunk-user.md` 重写）：
  明确三层拆分顺序——先切 3~8 个业务领域大块（4~12 字业务名词短语，兜底「系统支撑」），每领域 2~8 个小模块（分段版 1~6），每模块 2~8 条需求点；
  输出 `modules[]` 为 `{ domain, module, abbr }`，分段版要求跨段同名模块/领域保持相同命名。
- 合并与校验：`PlanMerger` 合并时同名模块以首次缩写为准并补齐/保留 `domain`（新增 `normalizeDomain`）；
  `TestCaseValidator.validatePoints(plan, idPrefix, noun, requireDomain)` 新增重载，仅测试用例生成（`TestCaseWriterAgent` 两处）强制 `requireDomain=true`——
  缺 domain 报「模块「X」缺少 domain（所属业务领域大块）：需先把需求按业务领域分块，再在领域下拆小模块」并回灌重试；变更验收复用 PointPlan 时 `requireDomain=false` 不受影响。
- 单测新增 `PlanMergerTest`：跨分段保留/补齐 domain、`requireDomain` 校验与「未分领域」兜底；后端单测全绿。
- 旧任务兼容与回填：读旧 `points_json` 时 modules 没有 domain 全部归入「未分领域」，列表/脑图顶部给提示「重新拆分需求点后会按三层生成」；
  本次用模型（`test-case-writer` 配置的 deepseek）按 214 个模块职责摘要把真实任务 1 回填成 12 个业务领域（如 客户信息管理 20 / 审批流程与任务办理 24 /
  风险分类与保后检查 26 / 权限与用户管理 17 等），只写 `modules[].domain`，不动模块名、缩写、需求点与用例关联（原值备份 `/tmp/task1_points_backup.json`）。

**前端：需求点脑图（`ModulePointMindmap.vue`，纯 SVG 无新依赖）**

- 挂在「模块汇总」tab，工具栏视图切换「脑图 / 列表」（默认脑图），搜索框同时匹配业务领域名、模块、缩写、职责摘要、需求点 id/说明/来源原文（命中即自动展开）。
- 层级树：深色根「需求点拆分 · N 领域 · M 模块 · K 需求点」→ 业务领域（默认收起，右侧 +N 模块）→ 小模块（缩写 · N 点 · M 例 · 关联 D）→ 需求点（RP-x · 摘要）；
  点击领域/模块展开或收起并居中；节点预算 2500、需求点总数 > 1500 时「展开全部」只展开到模块层并提示（任务 1 共 1486 点，可全展开 1713 节点）。
- 模块关联性：模块节点显示关联条数；点击模块在节点右侧画出与上下游模块的依赖弧线（按类型着色虚线 + 箭头 marker，
  悬停显示 from → to（类型）原因），并在右侧 380px 详情面板展示「模块职责 / 关联模块 chips（前置依赖先测、被依赖后续，点击跳「依赖拓扑」tab）/ 需求点列表」；
  点击需求点切换为需求点详情（领域/模块/用例数 tags、来源原文、所属模块按钮）；详情面板**点击节点后才出现**，可关闭。
- 画布交互：工具栏 展开全部 / 收起到业务领域 / 适应视图 / 全屏（Esc 退出）+ 左下缩放按钮 + 右下 canvas 小地图；
  `autoFrame` 整图缩到 0.45 以下时按 0.85 比例聚焦根节点，「适应视图」才看全貌（scale < 0.4 给提示）；拖拽平移带 3px 防误点阈值。
- 列表视图（`ModuleSummaryPanel.vue` 改造）：按业务领域分组（领域头：领域名、模块数、需求点数，可折叠），领域内模块卡片与原有职责/依赖 chips/需求点表格保持不变；
  「展开全部 / 收起全部」仅在列表模式显示（脑图自带工具栏）。
- 用例详情改为点击才出现（`CaseWorkbenchPanel.vue`）：删除常驻/折叠竖条与自动选中，默认无右侧面板；点用例（分组/平铺/脑图三种视图一致）才出现
  `.wb-detail`（顶部「用例详情 + 关闭按钮」，内含 `CaseDetailPanel` 上/下一条切换）；关闭后清空选中并清除列表/脑图高亮；筛选掉当前选中用例时自动关闭详情。

**验证**

- `cd frontend && npm run build`（vue-tsc + vite）通过；后端 `mvn test` 全绿；后端重启加载新提示词与校验。
- Playwright 走查真实任务 1（12 领域 / 214 模块 / 1486 需求点 / 3693 用例 / 217 依赖边），全程无 4xx / JS 报错：
  模块汇总默认脑图 13 节点（根 + 12 领域）、无详情面板；点领域「客户信息管理」展开 20 个模块；点模块出现模块详情（职责 / 11 条关联 chip / 5 个需求点）
  并画出 8 条依赖弧线；点需求点切到需求点详情（RP-3 + 来源原文）；关闭详情后节点高亮清除；搜索「授信额度」筛出 5 领域 / 18 模块 / 51 需求点；
  收起到业务领域回到 13 节点；展开全部 1713 节点；适应视图出全貌提示；全屏 + Esc；列表视图 12 个领域分组 / 214 张模块卡片，依赖 chip 跳「依赖拓扑」；
  测试用例 tab 分组/平铺/脑图三种视图默认都无详情、点用例才出现、下一条 2 / 3693、关闭后详情与选中高亮均清除。

**已知边界**：旧任务没有 domain 时统一归「未分领域」（需重新拆点或回填）；脑图只画当前已展开（可见）模块之间的依赖弧线，
其余关联通过右侧详情 chips 跳「依赖拓扑」查看。

## 8.9 用例暂存与确认入库（2026-12-18）

用户要求：「用例生成后应该是暂存的状态，需要用户确认后才能入库变为持久态」。

**后端：生成只写暂存区，确认才入持久态**

- 状态机新增 `CaseStatus.CASES_STAGED`（用例待确认）：`CREATED → POINTS_READY → CASES_STAGED → CASES_READY`；
  `canAuthor()` 允许 `POINTS_READY / CASES_STAGED / CASES_READY / FAILED`，`canConfirm()` 仅 `CASES_STAGED`。
- `test_case_task` 新增列：`staged_cases_json`（TEXT，暂存用例 JSON）、`staged_case_count`（暂存条数）；
  `cases_json / case_count` 明确为「已入库持久态」，两者互不覆盖。
- `author`：生成结果只写 `staged_cases_json / staged_case_count`，状态置 `CASES_STAGED`，**不动已入库的 `cases_json / case_count`**；
  说明文案「已生成 N 条测试用例（暂存待确认），确认入库后才会持久保存并可导出 cases.md」。
- `confirmCases`（`POST /{id}/confirm-cases`）：把暂存搬进 `cases_json / case_count`、清空暂存区、状态 → `CASES_READY`，
  记操作记录 `CONFIRM`（动作名「确认用例入库」，说明「确认入库 N 条测试用例（暂存 → 持久态）」）；无暂存报 400「当前没有待确认的暂存用例，请先生成测试用例」。
- `discardStaged`（`POST /{id}/discard-staged`）：只清暂存区，保留已入库用例；状态回 `CASES_READY`（有持久用例）或 `POINTS_READY`（无），
  记操作记录 `DISCARD`（动作名「丢弃暂存用例」）。
- `export`：只要存在暂存待确认用例就拒绝导出（即使库里有旧持久用例，避免导出的内容与页面预览不一致），
  报 400「测试用例尚未确认入库（暂存 N 条），请先确认入库或丢弃暂存再导出」；确认或丢弃后恢复导出。
- `plan`（重新拆点）：清空暂存 + 清空持久用例（回到 `POINTS_READY`）；`detail` 同时返回 `cases`（持久态）与 `stagedCases`（暂存）。
- **SQLite 历史库兼容**：`test_case_task.status` 的 CHECK 约束是首次建表时按旧枚举写死的（`check (status in ('CREATED','POINTS_READY','CASES_READY','FAILED'))`），
  Hibernate `ddl-auto=update` 只补列不改 CHECK，写入 `CASES_STAGED` 会报 `SQLITE_CONSTRAINT_CHECK`。
  新增 `config/SqliteCaseStatusMigration`（`ApplicationRunner`，幂等）：启动时读 `sqlite_master` 建表语句，若 CHECK 缺 `'CASES_STAGED'`
  则在事务内重建 `test_case_task`（改名 → 按新 CHECK 建表 → 全列搬回 → 删旧表）；非 SQLite 或已含新状态直接跳过。
  新库由 Hibernate 直接按新枚举建 CHECK，无需迁移。
- 单测：`TestCaseStagingTest`（暂存只写暂存列 / 确认搬入持久 + 导出恢复 / 重新生成不覆盖持久且暂存期间禁止导出 / 丢弃保留持久 /
  重新拆点清空暂存与持久 / 无暂存时确认与丢弃报错）与 `SqliteCaseStatusMigrationTest`（旧 CHECK 重建、数据保留、二次执行幂等）
  全部通过；`mvn test` 全绿。

**前端：暂存标签、提示条与确认/丢弃操作**

- `api/testcase.ts`：`CaseStatus` 加 `'CASES_STAGED'`；`TestCaseTask` 加 `stagedCaseCount`；`TestCaseTaskDetail` 加 `stagedCases`；
  新增 `confirmCaseTask(id)` / `discardStagedCases(id)`。
- 列表页 `TestCaseView.vue`：状态标签「用例待确认（warning）/ 用例已入库（success）」；用例列显示持久条数 + `+N 暂存` 标签；
  行内新增「确认入库」按钮（仅 `stagedCaseCount > 0`，弹窗说明将被替换的已入库条数）；暂存期间行内「导出 cases.md」禁用。
- 详情页 `TestCaseDetailView.vue`：头部统计拆成「已入库用例 N / 暂存待确认 M」；暂存时出现黄色提示条
  （本次生成 M 条未入库、页签展示的是暂存内容可预览、确认入库后持久并可导出、重新生成只覆盖暂存不影响已入库 N 条）并带「确认入库 / 丢弃暂存」小按钮；
  顶部按钮「生成用例」在已有暂存或已入库用例时显示为「重新生成用例」，暂存时出现「确认入库 / 丢弃暂存」、隐藏「导出 cases.md」；
  「测试用例」页签标签为「测试用例（N 暂存）」，工作台三视图与「模块汇总」脑图均以暂存内容预览（无暂存时用持久态）；
  确认/丢弃均有二次确认弹窗，成功后刷新详情并保留当前页签。

**验证（2026-12-18）**

- 接口级（脚本 `/tmp/staging_e2e.py`，MOCK 任务）：新建 → plan → author 得到 `CASES_STAGED` / `caseCount=0` / `stagedCaseCount=4`；
  详情 `cases=0, stagedCases=4`；暂存态导出 400「尚未确认入库」；confirm → `CASES_READY` / 持久 4 / 暂存清零 / 导出 200；
  再次 author → 状态 `CASES_STAGED` 且 `caseCount` 仍为 4 / 暂存 4，导出仍 400；discard → `CASES_READY` 保留 4 条、导出恢复；
  重复 confirm / discard 均报 400 可读错误；无持久用例时 author → discard 回到 `POINTS_READY`；操作记录出现「确认用例入库」「丢弃暂存用例」；
  真实任务 1 仍 `CASES_READY` / 3693 条 / `stagedCaseCount=0` / 导出正常。
- 页面（Playwright 走查任务「暂存流转演示（可删）」）：列表「用例待确认」+「+4 暂存」+ 行内「确认入库」+ 暂存期间导出禁用；
  详情状态标签「用例待确认（暂存）」、头部「已入库用例 4 / 暂存待确认 4」、暂存提示条、按钮「重新生成用例 / 确认入库 / 丢弃暂存」且隐藏导出、
  页签「测试用例（4 暂存）」预览暂存用例、模块汇总可渲染；确认弹窗 → 入库后状态「用例已入库」、提示条消失、导出按钮出现、页签恢复「测试用例（4）」、
  操作记录出现「确认用例入库」；重新生成 → 丢弃暂存保留 4 条；列表行内确认入库后状态/标签/按钮均正确；全程无 4xx / JS 报错。
- `npm run build`（vue-tsc + vite）通过；截图 `/tmp/p3_staged_list.png`、`/tmp/p3_staged_detail.png`、`/tmp/p3_confirmed_detail.png`、`/tmp/p3_list_after_confirm.png`。

**已知边界**：确认入库会用暂存结果整体替换旧的持久用例（弹窗会提示当前已入库条数）；重新拆点会同时清空暂存与持久用例；
历史 SQLite 库的 CHECK 约束迁移在启动时自动完成（仅重建一次，幂等）。

## 9. 下一步

- ② 变更验收（acceptance-case-writer）：已完成，见 [acceptance-case.md](acceptance-case.md)；本模块的 `TestCaseValidator` 与
  `TestCaseMarkdownExporter` 已泛化（`validatePoints(plan, idPrefix, noun)` 与 `toMarkdown(title, provider, plan, set, 清单标题, 名词)`）供其复用。
- ③ 用例执行（test-case-runner）：已完成，见 [test-case-execution.md](test-case-execution.md)；本模块导出的 cases.md 可直接作为它的输入。
