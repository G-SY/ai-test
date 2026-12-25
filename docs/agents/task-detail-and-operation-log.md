# 任务详情页与操作记录（三个用例模块通用）

列表页只显示任务的「最后状态 + 一行说明」；一个任务实际会被反复操作（拆分 / 生成 / 执行 / 重试），
只看一行会以为「一个任务只有一条记录」，失败原因也被截断。为此三个任务型模块（测试用例生成 / 变更验收用例 / 用例执行）
统一补了**独立详情页 + 多条操作记录**。

## 1. 操作记录（后端）

- 表 `task_operation_log`（`oplog.entity.OperationLog`）：
  `task_type`（TESTCASE / ACCEPTANCE / TESTRUN）、`task_id`、`action`（CREATE / PLAN / AUTHOR / RUN / LEGACY）、
  `status`（SUCCESS / FAILED）、`provider`、`operator_name`、`duration_ms`、`message`（TEXT，完整说明 / 错误摘要）、
  `detail`（TEXT，失败时异常链 + 堆栈）、`created_at`。
- `oplog.service.OperationLogService`：
  - `recordSuccess(...)`：在耗时动作的事务外调用（自己开短事务）；
  - `recordFailure(...)`：在 FailureRecorder 的 `REQUIRES_NEW` 事务里调用（加入同一个事务，避免 SQLite 单连接下事务嵌套卡死）；
  - `list(taskType, taskId)`：按 id 倒序返回 `OperationLogVO`（带 `actionLabel` 中文标签）；
  - `deleteAll(...)`：删除任务时在同一事务里清掉记录。
- 记录的时机：创建任务（CREATE）、拆分/生成/执行成功（SUCCESS + 耗时 + 操作人）、
  执行抛非业务异常（FAILED + `ErrorText.headline` 摘要 + `ErrorText.detail` 完整堆栈，detail 上限 16000 字）。
  `BusinessException`（未配置模型、正在执行、状态不允许）不算任务失败，仍直接回给前端。
- 历史任务：`OperationLogBackfill`（ApplicationRunner）启动时给没有记录的老任务补一条 `LEGACY / 历史状态` 记录，
  避免老任务点进详情页看到空白。
- 详情接口在原 `GET /api/eval/{testcase|acceptance|testrun}/{id}` 的返回里直接带上 `logs`，不新增接口。

## 2. 详情页（前端）

三个独立路由（静态子路由，权限码沿用模块的查看权限）：

| 路由 | 页面 | 权限 |
| --- | --- | --- |
| `/eval/testcase/:id` | `views/eval/TestCaseDetailView.vue` | `eval:testcase` |
| `/eval/acceptance/:id` | `views/eval/AcceptanceDetailView.vue` | `eval:acceptance` |
| `/eval/testrun/:id` | `views/eval/TestRunDetailView.vue` | `eval:testrun` |

列表页的「详情」按钮改为跳转详情页（原抽屉已移除）。详情页结构：

- 顶部：返回列表、任务名称、状态 / 提供方标签、关键计数、执行动作按钮（拆分、生成、执行、导出）、
  「最近状态」完整文案、元信息（文件 / 地址 / 创建人 / 时间）；
- 页签第一个固定为「操作记录（N）」，用通用组件 `components/OperationLogTable.vue`：
  时间 / 动作 / 结果 / 耗时 / 执行人 / 提供方 / 说明（完整显示不截断），
  失败记录左侧箭头可展开 `pre` 查看异常链 + 堆栈；
- 其余页签沿用原抽屉内容（用例、需求点/验收点、原文/变更说明、执行结果、执行报告）。

## 3. 已验证

- `mvn -o test` 39 项全绿（新增 `ErrorTextTest` 4 项：摘要拼根因、无 message 回退类名、detail 含异常链与堆栈、动作标签）。
- API：MOCK 三个模块分别产生 3 / 3 / 2 条操作记录（创建 → 拆分 → 生成 / 创建 → 执行），且删除任务连带清掉记录；
  失败路径（临时把 test-case-writer 的 key 换成无效值再还原）产生 FAILED 记录：
  message 带 401 详情，detail 含完整堆栈（16000 字截断），耗时 141ms、操作人 admin。
- 历史任务补齐：任务 1「省担保项目」启动后自动多出一条「历史状态 / 失败」记录。
- Playwright 走查：三个详情页可打开、操作记录多条、展开错误详情、各页签与页内执行按钮均正常，
  无 console error、无 4xx；测试数据已清理。
