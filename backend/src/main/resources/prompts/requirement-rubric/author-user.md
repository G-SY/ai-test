# 任务：编写单个领域的评测检查点

任务名称：{{taskTitle}}

## 本次目标领域

- domainId：{{domainId}}
- 序号（index）：{{domainIndex}}
- 领域字母（letter）：{{domainLetter}}
- 领域名称：{{domainTitle}}
- 领域边界：{{domainBoundary}}
- 其他领域（仅供判断承接关系，不要在此编写）：{{otherDomains}}

## 来源文件

{{sourceList}}

## 来源正文

{{sources}}

## 要求

1. 只为本领域编写检查点，不写其他领域的内容；跨领域的部分在 boundary.excludes 里说明归属。
2. 检查点 id 使用本领域字母：{{domainLetter}}01、{{domainLetter}}02… 从 01 连续编号。
3. 需求组 id 使用 {{domainId}}-G1、{{domainId}}-G2… 连续编号，每个需求组要有 boundary 说明业务范围。
4. 每条检查点的 criteria 只填有原文依据的维度，behavior 最多 2 条。
5. 每条检查点必须给出 anchors，file 用来源文件名（如 spec.md），行号用原文真实一基行号。
6. priorityCandidate 只标记对核心业务闭环最关键的那些（宁缺毋滥，可以全为 false），最终高优由程序按上限截断。
7. 只输出 DomainRubric JSON，不带代码块标记与解释。

输出结构：
{
  "domainId":"{{domainId}}",
  "index": {{domainIndex}},
  "letter":"{{domainLetter}}",
  "title":"...",
  "boundary":{"covers":["..."],"excludes":["..."],"onlyEvaluates":["..."]},
  "groups":[{"groupId":"{{domainId}}-G1","name":"...","boundary":"...","checkpoints":[{"id":"{{domainLetter}}01","title":"...","priorityCandidate":false,"background":"...","criteria":{"trigger":[],"precondition":[],"behavior":[],"constraint":[],"result":[],"permission":[]},"anchors":[{"file":"spec.md","start":1,"end":9}]}]}]
}
