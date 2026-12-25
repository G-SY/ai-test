# 任务：校验候选规范需求

任务名称：{{taskTitle}}
领域：{{domainTitle}}（{{domainId}}）

## 检查点清单（rubric，必读且逐条判定）

{{rubric}}

## 来源文件（PRD，仅用于理解语境，不能作为候选证据）

{{sourceList}}

{{sources}}

## 候选文件（证据只能来自这里）

{{candidateList}}

{{candidate}}

## 要求

1. 逐条判定上面 rubric 的全部检查点，一条不漏、不合并、不新增。
2. 每条给 verdict（pass / fail）、evidence（候选文件 + 行号）、note（一句话，说明通过依据或具体缺口）。
3. 只输出 JudgeReport JSON，不带代码块标记与解释：

{"domainId":"{{domainId}}","items":[{"itemId":"A01","verdict":"pass","evidence":[{"file":"candidate/xxx.md","start":1,"end":9}],"note":"..."}]}
