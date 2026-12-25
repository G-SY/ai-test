# 规范需求评测 Agent（v1）

本目录定义 ai-test 平台上的两个 LLM Agent，口径来自 `sdd-benchmark`（`skills/requirement-rubric/` 与 `benchmark_evaluator/judge.py`）。

> **落地状态（v1 已完成）**：Spring Boot 3.5.16 + Spring AI 1.1.8 已接入；DTO / 校验器 / Prompt 加载 / 两个 Agent 服务 / 计分器已实现并有单测；任务编排、REST 接口、前端页面已完成（MOCK 提供方全链路可跑）。待做：真实模型回归、检查点人工编辑、`mode=review` 只读审计。
>
> 编排与接口见 [orchestration-and-api.md](orchestration-and-api.md)。
>
> 测试用例生成（`test-case-writer` → 平台 Agent）见 [test-case-generation.md](test-case-generation.md)。
>
> 变更验收用例（`acceptance-case-writer` → 平台 Agent）见 [acceptance-case.md](acceptance-case.md)。
>
> 用例执行（`test-case-runner` → 平台 Agent + agent-browser 浏览器 worker）见 [test-case-execution.md](test-case-execution.md)。
>
> 三个用例模块通用的任务详情页与操作记录见 [task-detail-and-operation-log.md](task-detail-and-operation-log.md)。

| Agent | 定位 | 输入 | 输出 |
| --- | --- | --- | --- |
| **A. 评测要点生成**（`requirement-rubric-author`） | 把 PRD/规范需求拆成按业务领域分组、可追溯、可判定的等权 pass/fail 检查点 | PRD 全文（含行号）+ 领域规划 | `DomainRubric` JSON（每领域一份） |
| **B. 规范需求评测校验**（`requirement-rubric-judge`） | 拿检查点逐条判定候选需求是否覆盖，输出证据与结论 | `DomainRubric` JSON + PRD + 候选需求 | `JudgeReport` JSON（pass/fail + 证据行号） |

## 与 sdd-benchmark 的对应关系

| sdd-benchmark 阶段 | ai-test v1 | 说明 |
| --- | --- | --- |
| `plan`（领域规划） | Agent A `mode=plan` | 一次调用，产出 `DomainPlan` |
| `author`（每领域写标准） | Agent A `mode=author` | 一领域一次调用，可并行 |
| `integrate` / `arbitrate`（跨域整合与仲裁） | v1 用确定性校验替代 | 见「为什么 v1 砍掉仲裁」 |
| `review`（独立 reviewer PASS/REVISE） | 迭代项，复用 Agent B 的 `mode=review` 预留位 | 规格中已留接口 |
| `priority`（高优标记） | 代码按 `ceil(总数 × 30%)` 上限截断 | Agent 只给 `priorityCandidate`，不自行计数 |
| `judge` worker | Agent B `mode=judge` | 一领域一次调用 |
| `synthesis` + 计分 | 代码聚合 | **模型不算分**，分数由 `pass/(pass+fail)` 派生 |

## 为什么这样切分

1. **一个领域一次调用**。检查点要按业务闭环分组，一次让模型看完整 PRD 写全量领域，实测会出现「后半段检查点粒度变粗」。切领域后单次上下文稳定，也方便失败重试只重跑一个领域。
2. **模型只产结构化数据，不产 Markdown 表格**。sdd-benchmark 用表格是为了给人和 CLI 看；平台要入库、要前端渲染、要重算分，所以统一出 JSON，Markdown 由前端或导出器生成（格式与 `case-output-format.md` 一致即可）。
3. **契约校验放代码里**。覆盖全集、恰好一次、pass 必须有证据、证据行号必须落在候选文件真实行号内——这些必须是确定性的，不能指望模型。
4. **模型不算分**。与 `judge.md` 一致：计数、分数、高优上限全部由代码派生，避免模型算术漂移。

## 为什么 v1 砍掉仲裁

`review → arbitrate` 是为了让标准本身更稳（独立 reviewer 挑漏项、主 agent 逐条接受/降级/拒绝）。它的成本是 **每领域再多 2 次调用 + 一套仲裁报告**。v1 用更便宜的手段兜住主要风险：

- 漏项 → `check-coverage`（代码扫 PRD 里的表格/操作清单关键动词，检查是否被某些检查点命中）；
- 无来源扩写 → 每个检查点必须带 `anchors`，且锚点行号必须真实存在；
- 粒度失控 → 单检查点 `behavior` 长度与数量上限校验。

等这两条真跑起来发现不够，再把 `mode=review` 打开。

## 文件清单

| 文件 | 内容 |
| --- | --- |
| `rubric-author-agent.md` | Agent A 规格：职责、输入、输出契约、生成规则、自检、失败模式 |
| `rubric-judge-agent.md` | Agent B 规格：职责、判定规则、证据规则、输出契约、禁止项 |
| `schemas/domain-plan.schema.json` | 领域规划 JSON Schema |
| `schemas/domain-rubric.schema.json` | 领域检查点 JSON Schema |
| `schemas/judge-report.schema.json` | 校验结果 JSON Schema |
| `examples/domain-rubric.example.json` | 一份真实形态的 `DomainRubric`（劳保用品领域，2 条检查点） |
| `examples/judge-report.example.json` | 对应的 `JudgeReport`（1 pass + 1 fail） |
| `spring-ai-mapping.md` | Spring AI 落地：DTO、ChatClient、校验钩子、重试、Controller 草图 |
| `orchestration-and-api.md` | 状态机、REST 接口、数据模型、MOCK/LLM 提供方切换与验证结果 |
| `test-case-generation.md` | 测试用例生成 Agent：Prompt 资产、两阶段 Agent、Validator、接口与页面 |
| `acceptance-case.md` | 变更验收用例 Agent：与用例生成同构，输入换成变更说明、验收点 AP-x |
| `test-case-execution.md` | 用例执行 Agent：cases.md + 被测地址 → 浏览器逐条执行 → 通过/失败/阻塞 + 执行报告 |
| `task-detail-and-operation-log.md` | 任务详情页（独立路由）与操作记录表：多条历史、失败完整堆栈可展开 |
| `../../backend/src/main/resources/prompts/requirement-rubric/*` | 可直接加载的 system/user prompt 模板 |

## 使用顺序（推荐）

1. 先读两个 agent 规格，确认口径；
2. 拿 `sdd-benchmark` 里 `benchmarks/requirement_design/cases/` 的任意一份 PRD（如 `001-ehs-management-system/spec.md`）手工走一遍：Agent A 出 `DomainRubric` → 人工对照该 case 的 `review_assets/` 看是否符合预期；
3. 再接 Spring AI，按 `spring-ai-mapping.md` 落 DTO 与校验器；
4. 最后接前端页面与评分聚合。
