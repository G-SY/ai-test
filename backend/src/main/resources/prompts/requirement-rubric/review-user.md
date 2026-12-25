# 任务：审计这份评测尺子

任务名称：{{taskTitle}}
领域：{{domainTitle}}（{{domainId}}）

## 待审计的检查点清单

{{rubric}}

## 来源文件（PRD，唯一事实依据）

{{sourceList}}

{{sources}}

## 要求

1. 逐条核对上面检查点与 PRD 原文：来源是否成立、覆盖是否有明显漏项、原子性是否达标、是否可判定。
2. 只出意见，不改检查点，不输出新 rubric。
3. 只输出 RubricReview JSON：

{"domainId":"{{domainId}}","verdict":"PASS","findings":[]}

有问题时把 verdict 改成 REVISE 并按格式补 findings（含 severity、type、checkpointId、issue、evidence、suggestion、suggestedField、suggestedText）。
没问题时输出现空 findings 的 PASS，不要为了显得认真而编造问题。
