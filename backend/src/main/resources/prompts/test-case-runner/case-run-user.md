# 待执行用例

- 编号：{{caseId}}
- 标题：{{caseTitle}}
- 优先级：{{priority}}
- 前置：{{precondition}}
- 步骤：
{{steps}}
- 期望：{{expected}}

# 执行上下文

- 被测地址：{{targetUrl}}
- 测试素材目录：{{assetsPath}}
- 登录账号：{{loginAccount}}
- 登录密码：{{loginPassword}}

# 已执行的动作记录（按时间顺序）

{{history}}

# 当前页面快照

{{snapshot}}

请判断下一步：给出 action（conclusion=继续）或直接给结论（通过 / 失败 / 阻塞）。只输出 JSON。