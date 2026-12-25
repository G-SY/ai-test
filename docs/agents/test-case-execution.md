# 用例执行（test-case-runner → 平台 Agent）

把本机 skill `~/.claude/skills/test-case-runner` 对接到平台。前两个模块（用例生成 / 变更验收）都是
「模型产结构化 JSON → 代码组装 Markdown」，本模块多了一步 **真实浏览器操作**：读 cases.md + 被测地址，
用 `agent-browser` CLI 打开页面、按模型决策一步步操作、对照期望判 **通过 / 失败 / 阻塞**，最后出执行报告。

- 输入：cases.md（6 列表格）+ 被测地址（必填）；可选 测试素材目录、登录账号/密码、是否允许不可逆动作
- 输出：执行结果（逐条结论 + 实际结果 + 页面证据 + 截图路径）+ Markdown 执行报告

## 1. skill 到平台的映射

| skill 里的东西 | 平台里的对应物 |
| --- | --- |
| `SKILL.md` 流程与规则 | `resources/prompts/test-case-runner/{case-run-system,case-run-user}.md`（`PromptTemplate` root=`test-case-runner`） |
| 浏览器 worker（agent-browser） | `agent-browser` CLI 0.45.1，由 `AgentBrowserCli` 用 `ProcessBuilder` 调用；会话名 `aitest-run-<taskId>`，每个任务先 `close` 再 `open`，结束 `close` |
| 「一次一步、看页面再决策」循环 | `BrowserRunProvider` + `CaseRunAgent`：`snapshot` → 模型决策 → 执行一个动作 → 再 `snapshot`，最多 `app.agent.test-run.max-steps`（默认 8）轮 |
| 结论 通过 / 失败 / 阻塞 | `RunResult.conclusion`；失败必须写清「期望 X，实际 Y」并带证据；阻塞写清卡在哪一步 |
| 不允许不可逆操作 | `RunGuard`：步骤含 删除 / 支付 / 提交订单 / 下单 / 退款 / 发短信 / 发送短信 / 清空 / 重置密码 / 注销，且任务未开启「允许不可逆动作」→ 直接判阻塞，不交给模型 |
| 期望必须可观察 | `RunGuard` 复用 `TestCaseValidator.vagueWord`，期望含模糊词 → 直接判阻塞 |
| 上传文件需要素材 | 步骤含 上传 / 选择文件 / 附件 且未填「测试素材目录」→ 判阻塞（不猜文件） |
| `scripts/check_report.py` 机判规则 | 报告格式按脚本契约生成（见第 4 节），已实测两份报告都过脚本 |
| 案例结论 `【推断】` / `【待确认】` 前缀 | 解析时原样保留在编号里，报告里也原样带出，方便回查用例来源 |

## 2. 一次执行的流程

```
TestRunService.run(id)
  1. guarded(id, "执行用例")       // running map 互斥：同一任务不能并发跑两遍
  2. 读 casesJson → List<RunCase>  // 短读
  3. 构造 RunContext（targetUrl / assetsPath / loginAccount / loginPassword / screenshotDir）
  4. 事务外：resolveProvider(task.provider).run(context)
        ├─ MOCK → MockRunProvider（演示数据，规则与真执行一致）
        └─ LLM  → BrowserRunProvider
              for 每条用例:
                RunGuard.blockedByGuard(case, ctx) → 命中即阻塞，不开浏览器
                open targetUrl → snapshot → 最多 maxSteps 轮:
                    CaseRunAgent.decide(case, ctx, snapshot, history)
                    → conclusion ∈ {通过, 失败, 阻塞} → 截图 + 返回
                    → conclusion = 继续 且有 action → 执行动作 → 重新 snapshot
                超过 maxSteps → 阻塞（说明超过最大步数）
  5. normalizeResults：用例没拿到结论的一律补「阻塞」，保证每条用例都有结果
  6. TransactionTemplate 短事务：写 resultsJson / 计数 / status=REPORT_READY / reportMarkdown
  7. 返回 RunTaskVO（message = 执行完成：通过 X / 失败 Y / 阻塞 Z（共 N 条））
```

执行报错（浏览器起不来、模型输出解析失败等）由 `RunFailureRecorder`（`REQUIRES_NEW`）把任务置 `FAILED` 并记 message；
业务校验类 `BusinessException`（如任务没有用例、任务正在执行）不标 FAILED，直接回给前端。

### 动作指令（模型只输出一个动作）

| cmd | 说明 | 映射到 agent-browser |
| --- | --- | --- |
| `click` / `dblclick` | 点击 | `click <ref>` / `dblclick <ref>` |
| `fill` | 清空并填入 | `fill <ref> <value>` |
| `type` | 追加输入 | `type <ref> <value>` |
| `press` | 按键（如 Enter） | `press <value>` |
| `select` | 下拉选择 | `select <ref> <value>` |
| `upload` | 上传素材文件（用 assetsPath 下的真实文件） | `upload <ref> <path>` |
| `wait` | 纯数字=等待毫秒；其他=等待文本出现 | `wait <n>` / `wait --text <value>` |
| `scroll` | 滚动页面 | `scroll <value>` |
| `none` | 不再操作，只等判定 | — |

模型每次只给一步、且必须用**当前最新快照**里的 ref，避免元素失效。

## 3. Agent 与 Prompt

`agent/testrun/service/CaseRunAgent`

- 输入变量（`case-run-user`）：`caseId / caseTitle / priority / precondition / steps / expected / targetUrl /
  assetsPath / loginAccount / loginPassword / history / snapshot`
- 输出契约：`{"conclusion":"继续|通过|失败|阻塞","actual":"","evidence":"","action":{"cmd":"","target":"","value":""}}`
  → `LlmJson.parse(raw, Decision.class)`，解析失败抛 `IllegalStateException("模型输出无法解析为执行决策：…")`
- `case-run-system` 里写死了 10 条判定规则：基于页面证据判定、失败写期望 X 实际 Y、找不到元素判阻塞、
  不可逆未允许判阻塞、期望不可观察判阻塞、缺素材判阻塞、不改用例、遇到登录页可用给定账号自动登录、
  每次只做一个动作并用最新 ref、同一元素失败 2 次改判阻塞。
- 模型配置走 `ModelFeature.TEST_CASE_RUNNER`（`feature_code = test-case-runner`），在
  「系统管理 → 模型配置」里单独配一行，默认 `deepseek-flash`、关闭深度思考。

## 4. 执行报告契约（对齐 check_report.py）

`RunReportExporter.toMarkdown(task, cases, results)` 生成：

```markdown
# <任务名> 执行报告

- 被测地址：...
- 用例文件：cases.md（N 条）
- 执行方式：浏览器执行 + 模型判定
- 生成时间：2026-12-17 15:32:19

## 汇总

| 总用例数 | 通过 | 失败 | 阻塞 | 通过率 |
|---|---|---|---|---|
| 2 | 2 | 0 | 0 | 100.0% |

## 明细

| 编号 | 结论 | 实际结果 | 截图路径 |
|---|---|---|---|
| TC-UI-001 | 通过 | ... | .../TC-UI-001.png |

## 失败清单   ← 仅 failCount > 0 时出现

- **TC-xxx** 期望「...」，实际「...」
```

- 分隔行不带空格（`|---|---|---|---|`），结论只可能是 通过 / 失败 / 阻塞；
- `actual` 里没有证据时自动拼「；证据：<evidence>」，保证失败的每行都带证据；
- 单元格里的换行转空格、`|` 转全角 `｜`，不破坏表格；
- 导出文件名：`RunReportExporter.fileName(title)`（过滤非法字符 + `-执行报告.md`）。

## 5. 数据模型

表 `test_run_task`（`TestRunTask`，SQLite `ddl-auto: update` 自动建）：

| 字段 | 说明 |
| --- | --- |
| `target_url` | 被测地址 |
| `provider` | `LLM`（真实浏览器）/ `MOCK`（演示数据） |
| `cases_file_name` / `cases_markdown` / `cases_json` | 用例文件名、原文、解析后的 `List<RunCase>` |
| `assets_path` | 测试素材目录（可空） |
| `login_account` / `login_password` | 登录账号密码（可空，明文存库，仅内网测试环境用） |
| `allow_irreversible` | 是否允许不可逆动作，默认 false |
| `status` | `CREATED` / `REPORT_READY` / `FAILED` |
| `case_count` / `pass_count` / `fail_count` / `blocked_count` | 计数，由代码派生 |
| `results_json` | `List<RunResult>`（id / title / priority / conclusion / actual / evidence / screenshotPath） |
| `report_markdown` | 执行报告全文 |
| `message` | 建任务提示 / 执行完成汇总 / 失败原因 |

截图落在 `backend/data/run-screenshots/<taskId>/<编号>.png`；**删除任务时连同该目录一起清理**。

## 6. REST 接口

前缀 `/api/eval/testrun`，权限码 `eval:testrun`（菜单 + 页面）与 `:create / :run / :delete`。

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| GET | `/api/eval/testrun?page=&size=` | `eval:testrun` | 分页列表（倒序），返回 `RunTaskVO`（含通过率字符串） |
| GET | `/api/eval/testrun/{id}` | `eval:testrun` | 详情：任务 + 用例清单 + 执行结果 + 报告 |
| POST | `/api/eval/testrun?provider=` | `:create` | 创建任务，解析校验 cases.md；provider 缺省按模型开关选 LLM / MOCK |
| POST | `/api/eval/testrun/parse-file` | `:create` | 上传 .md/.txt/.docx/.pdf 解析成纯文本（复用 `DocumentTextExtractor`） |
| POST | `/api/eval/testrun/{id}/run` | `:run` | 逐条执行并生成报告（同步请求，可能数分钟；前端超时设 30 分钟） |
| GET | `/api/eval/testrun/{id}/export` | `eval:testrun` | 导出执行报告（未执行过返回 400「请先执行用例再导出执行报告」） |
| DELETE | `/api/eval/testrun/{id}` | `:delete` | 删除任务与截图目录；执行中禁止删除 |

## 7. 前端

- `frontend/src/api/testrun.ts`
- `frontend/src/views/eval/TestCaseRunView.vue`（菜单「质量评测 → 用例执行」，`/eval/testrun`）

列表列：任务名称 / 状态 / 提供方 / 被测地址 / 用例 / 通过 / 失败 / 阻塞 / 通过率 / 说明 / 更新时间 / 操作
（执行用例、详情、导出报告、删除）。新建弹窗：任务名称、被测地址（必填）、用例文件上传 + 文件名、
用例原文 textarea、测试素材目录（可空）、登录账号/密码（可空）、允许不可逆动作开关。
详情抽屉三页签：执行结果（编号 / 结论 / 实际结果 / 页面证据 / 截图路径）、用例清单、执行报告。
执行期间顶部有提示条，同一任务执行中禁用执行与删除按钮。

## 8. 已验证结果

- 单测：`mvn -o test` 35 项全绿（其中 `MarkdownCaseParserTest` 2 项、`RunReportExporterTest` 2 项）。
- MOCK：`/tmp/acceptance-llm.md`（10 条）→ 5 通过 / 3 失败 / 2 阻塞，报告过 `check_report.py --cases`。
- 真实浏览器（provider=LLM，target `http://localhost:5174/login`，3 条登录用例）：14.2s 全通过，
  截图落 `backend/data/run-screenshots/<id>/TC-LOGIN-001..003.png`，报告过 `check_report.py --cases`。
- 异常路径（4 条）：
  - 期望模糊「操作成功」→ `RunGuard` 挡下判阻塞；
  - 错误密码却期望登录成功 → 模型判失败，actual 写清「期望 X，实际 Y」并附 alert 证据；
  - 点不存在的「优惠券」按钮 → 模型判阻塞，actual 说明页面只有用户名/密码/登录按钮；
  - 步骤含「删除」且未允许不可逆 → `RunGuard` 判阻塞。
  报告同样过 `check_report.py --cases`。
- 页面走查（Playwright）：菜单「用例执行」→ 新建 → 执行（约 8s）→ 列表变「报告就绪 / 2 通过 / 通过率 100.0%」→
  详情三页签正常 → 导出下载 `UI-走查-登录页执行-执行报告.md` → 删除后列表清空且截图目录被清理；
  无 console error、无 4xx。

## 9. 已知边界

1. **依赖本机 `agent-browser` CLI**：查找顺序为 环境变量 `AGENT_BROWSER_BIN` → `PATH` →
   `/opt/homebrew/bin` / `/usr/local/bin` → `~/.local/state/fnm_multishells/*/bin`、`~/.nvm/versions/node/*/bin`。
   找不到时执行会返回 500「未找到 agent-browser CLI：请在服务器上执行 npm i -g agent-browser，或用环境变量 AGENT_BROWSER_BIN 指定可执行文件路径」。
2. **单任务串行执行**：任务内逐条顺序执行；`running` map 只保证同一任务不并发，不同任务会各自起浏览器会话（会话按 taskId 隔离）。
3. **步数上限**：`app.agent.test-run.max-steps`（默认 8）轮动作 / 判定，超出判阻塞，防死循环与模型成本失控。
4. **登录密码明文存库**：方便调试，仅适用于内网测试环境；上生产需接凭据管理或改为运行时输入。
5. **模型判定非 100% 稳定**：同一用例两次执行结论可能不同；阻塞 / 失败都会写清原因与页面证据，以便人工复核。
6. **截图路径为绝对路径**（`backend/data/run-screenshots/<taskId>/...`），跨机器分享报告时需要自行处理。
