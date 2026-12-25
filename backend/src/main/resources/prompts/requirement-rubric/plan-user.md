# 任务：领域规划

任务名称：{{taskTitle}}

## 来源文件

{{sourceList}}

## 来源正文

{{sources}}

## 要求

按独立业务闭环把上面的 PRD 拆成若干业务领域，只输出领域计划，不写检查点。

- 按业务闭环划，不按实体、不按单个操作、不按页面块；
- 简单来源允许只有一个领域；
- 每个领域的 description 必须写清三件事：边界内包含什么、边界外的内容归哪个领域、公共约束由谁承接；
- sourceAnchors 给出该领域主要依据的原文行号范围，用于导航，不是阅读限制；
- 只输出 JSON：
{"domains":[{"domainId":"...","title":"...","description":"...","sourceAnchors":[{"file":"spec.md","start":1,"end":20}]}]}

domainId 用小写字母加下划线，稳定可复用（后续重跑沿用同一 id）。
