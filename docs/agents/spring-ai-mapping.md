# Spring AI 落地映射

把上面两个 agent 接进 ai-test（Spring Boot 3.x + Java 21）。

> **已落地版本**：Spring Boot **3.5.16** + Spring AI **1.1.8**（Java 21）。升级后 `mvn test` 9 项契约校验全绿，`mvn spring-boot:run` 正常启动，登录/菜单/用户/资源接口回归 200。
>
> 已实现：DTO（`agent/requirement/dto`）、校验器（`contract/RubricValidator`、`contract/JudgeReportValidator`）、Prompt 加载（`prompt/PromptTemplate`、`prompt/DocumentRenderer`）、两个 Agent 服务（`service/RubricAuthorAgent`、`service/RubricJudgeAgent`）、计分器（`service/EvaluationScorer`）、配置（`config/AgentProperties`）。
>
> 未实现：任务编排与 Controller/前端（见第 6 节）。

## 1. 依赖与配置

已完成，见 `backend/pom.xml`：parent 升到 **3.5.16**，`spring-ai.version=1.1.8`，通过 `spring-ai-bom` 引入 `spring-ai-starter-model-openai`（springdoc 同步升到 2.8.13 以匹配 Boot 3.5）。

```yaml
spring:
  ai:
    # 模型连接信息不写在配置文件里：改在平台「系统管理 → 模型配置」页按功能维护
    # （存 ai_model_config 表，保存即生效，无需重启）。这里关掉自动配置，
    # 启动不依赖外部模型服务；实际调用由 ModelClientFactory 按库中配置构建 ChatClient。
    model:
      chat: none
      embedding: none
      image: none
      moderation: none
      audio:
        speech: none
        transcription: none

app:
  agent:
    rubric-author:
      concurrency: 4            # 领域并行度
      max-retries: 2            # 契约校验失败后的回灌次数
    rubric-judge:
      concurrency: 4
      max-retries: 2
      max-checkpoints-per-call: 60   # 超过则按需求组分片
```

启用步骤：管理员登录 →「系统管理 → 模型配置」→ 填接口地址（如 `https://api.deepseek.com`）、模型（如 `deepseek-flash`）、API Key → 打开「启用」→ 保存。保存后下一次调用即用新配置；Agent 每次调用时向 `ModelConfigService` 取 ChatClient（按配置指纹缓存），所以不需要重启。
未配置或未启用时应用照常启动、不依赖外部模型；此时新建评测任务默认走 `MOCK` 演示数据，显式指定 `provider=llm` 会得到指向配置页的可读报错。

## 2. 结构化输出 DTO

用 record，字段与 `schemas/*.json` 一一对应。Spring AI 的 `.entity(Class)` 会按 JSON Schema 反序列化并重试。

```java
public record Anchor(String file, int start, int end) {}

public record DomainPlanItem(String domainId, String title, String description, List<Anchor> sourceAnchors) {}
public record DomainPlan(List<DomainPlanItem> domains) {}

public record Criteria(
    List<String> trigger, List<String> precondition, List<String> behavior,
    List<String> constraint, List<String> result, List<String> permission) {}

public record Checkpoint(
    String id, String title, boolean priorityCandidate,
    String background, Criteria criteria, List<Anchor> anchors) {}

public record RequirementGroup(String groupId, String name, String boundary, List<Checkpoint> checkpoints) {}

public record Boundary(List<String> covers, List<String> excludes, List<String> onlyEvaluates) {}

public record DomainRubric(
    String domainId, int index, String letter, String title,
    Boundary boundary, List<RequirementGroup> groups) {}

public record JudgeItem(String itemId, String verdict, List<Anchor> evidence, String note) {}
public record JudgeReport(String domainId, List<JudgeItem> items) {}
```

## 3. Agent 服务

### 3.1 共用底座

```java
@Component
public class PromptLoader {
    private final ResourceLoader loader;

    public String load(String name) {   // name = "requirement-rubric/author-system"
        return new ClassPathResource("prompts/" + name + ".md")
                .getContentAsString(StandardCharsets.UTF_8);
    }
}
```

Prompt 放在 `backend/src/main/resources/prompts/requirement-rubric/` 下，用 `{{var}}` 占位，自己做一个极简替换（别引模板引擎，评测 prompt 里出现的花括号会和 Thymeleaf/FreeMarker 打架）：

```java
static String render(String template, Map<String, String> vars) {
    var out = template;
    for (var e : vars.entrySet()) {
        out = out.replace("{{" + e.getKey() + "}}", e.getValue());
    }
    return out;
}
```

### 3.2 Agent A：要点生成

```java
@Service
@RequiredArgsConstructor
public class RubricAuthorAgent {

    private final ChatClient.Builder builder;
    private final PromptLoader prompts;
    private final RubricValidator validator;
    private final AgentProperties props;

    private ChatClient client() {
        return builder.clone().build();
    }

    /** 阶段 1：领域规划 */
    public DomainPlan plan(String taskTitle, List<SourceFile> sources) {
        String user = prompts.render(prompts.load("requirement-rubric/plan-user"),
                Map.of("taskTitle", taskTitle,
                       "sourceList", renderSourceList(sources),
                       "sources", renderNumbered(sources)));

        DomainPlan plan = client()
                .prompt()
                .system(prompts.load("requirement-rubric/author-system"))
                .user(user)
                .call()
                .entity(DomainPlan.class);

        if (plan == null || plan.domains().isEmpty()) {
            throw new AgentContractException("领域规划为空");
        }
        return plan;
    }

    /** 阶段 2：单领域要点（可并行） */
    public DomainRubric author(String taskTitle, DomainPlanItem domain, int index,
                               List<DomainPlanItem> all, List<SourceFile> sources) {
        String letter = String.valueOf((char) ('A' + index - 1));
        String user = prompts.render(prompts.load("requirement-rubric/author-user"), Map.of(
                "taskTitle", taskTitle,
                "domainId", domain.domainId(),
                "domainIndex", String.valueOf(index),
                "domainLetter", letter,
                "domainTitle", domain.title(),
                "domainBoundary", domain.description(),
                "otherDomains", renderOthers(all, domain),
                "sourceList", renderSourceList(sources),
                "sources", renderNumbered(sources)));

        return callWithRetry(user, letter, x -> {
            DomainRubric rubric = x;
            validator.checkDomainRubric(rubric, sources, index, letter);
            return rubric;
        });
    }
}
```

### 3.3 Agent B：校验

```java
@Service
@RequiredArgsConstructor
public class RubricJudgeAgent {

    private final ChatClient.Builder builder;
    private final PromptLoader prompts;
    private final JudgeReportValidator validator;

    public JudgeReport judge(String taskTitle, DomainRubric rubric,
                             List<SourceFile> sources, List<CandidateFile> candidates) {
        String user = prompts.render(prompts.load("requirement-rubric/judge-user"), Map.of(
                "taskTitle", taskTitle,
                "domainTitle", rubric.title(),
                "domainId", rubric.domainId(),
                "rubric", toJson(rubric),
                "sourceList", renderSourceList(sources),
                "sources", renderNumbered(sources),
                "candidateList", renderCandidateList(candidates),
                "candidate", renderCandidateNumbered(candidates)));

        return callWithRetry(user, rubric, x -> {
            validator.check(x, rubric, candidates);
            return x;
        });
    }
}
```

### 3.4 回灌重试

Spring AI 自带 `entity()` 的解析重试，但**契约校验失败**（漏项、证据越界、pass 无证据）它不知道，要自己包一层：

```java
private <T> T callWithRetry(String userPrompt, Object expected, ValidatedCall<T> call) {
    String feedback = "";
    List<String> errors = List.of();

    for (int attempt = 0; attempt <= props.maxRetries(); attempt++) {
        String prompt = feedback.isEmpty() ? userPrompt
                : userPrompt + "\n\n# 上一次输出未通过校验，请修正后重新输出\n- " +
                  String.join("\n- ", errors);

        T result = builder.clone().build().prompt()
                .system(prompts.load(systemPromptName()))
                .user(prompt)
                .call()
                .entity(typeRef);

        errors = validator.errors(result, expected);
        if (errors.isEmpty()) {
            return result;
        }
        feedback = "retry";
    }
    throw new AgentContractException("契约校验连续失败：" + errors);
}
```

**关键点**：把校验器的错误消息原文回灌给模型（「A03 的 anchor 行号 1200 超出 spec.md 的 980 行」比「格式错误」有效得多）。

## 4. 校验器（必须由代码实现，不能靠模型）

```java
@Component
public class JudgeReportValidator {

    public List<String> errors(JudgeReport report, DomainRubric rubric, List<CandidateFile> candidates) {
        var errors = new ArrayList<String>();

        // 1. 全集覆盖，恰好一次
        var expected = rubric.groups().stream()
                .flatMap(g -> g.checkpoints().stream())
                .map(Checkpoint::id)
                .toList();
        var actual = report.items().stream().map(JudgeItem::itemId).toList();
        for (var id : expected) {
            if (!actual.contains(id)) errors.add("缺少检查点 " + id + " 的判定");
        }
        for (var id : actual) {
            if (!expected.contains(id)) errors.add("凭空多出检查点 " + id);
        }
        if (actual.size() != new HashSet<>(actual).size()) errors.add("存在重复判定的检查点");

        // 2. 取值与证据
        var allowed = candidates.stream().collect(toMap(CandidateFile::path, CandidateFile::lineCount));
        for (var item : report.items()) {
            if (!"pass".equals(item.verdict()) && !"fail".equals(item.verdict())) {
                errors.add(item.itemId() + " 的 verdict 只能是 pass/fail");
            }
            if ("pass".equals(item.verdict()) && item.evidence().isEmpty()) {
                errors.add(item.itemId() + " 判 pass 但没有证据");
            }
            for (var e : item.evidence()) {
                var lines = allowed.get(e.file());
                if (lines == null) {
                    errors.add(item.itemId() + " 的证据文件不在候选集合内：" + e.file());
                } else if (e.start() < 1 || e.end() < e.start() || e.end() > lines) {
                    errors.add(item.itemId() + " 的证据行号越界：" + e.file() + ":" + e.start() + "-" + e.end()
                            + "（该文件共 " + lines + " 行）");
                }
            }
        }
        return errors;
    }
}
```

## 5. 计分与聚合（纯代码）

```java
public EvaluationScore score(List<JudgeReport> reports, Map<String, Boolean> priority) {
    int pass = 0, fail = 0, priorityFail = 0;
    for (var r : reports) {
        for (var item : r.items()) {
            if ("pass".equals(item.verdict())) pass++;
            else {
                fail++;
                if (Boolean.TRUE.equals(priority.get(item.itemId()))) priorityFail++;
            }
        }
    }
    double parts = (pass + fail) == 0 ? 0 : (double) pass / (pass + fail);
    return new EvaluationScore(pass, fail, priorityFail, parts);
}
```

高优上限：`int cap = Math.min(40, (int) Math.floor(total * 0.3));`，对模型给的 `priorityCandidate` 只做**截断**，不重新排序、不加权。

## 6. 任务编排（一次评测长什么样）

```
POST /api/eval/requirement
  ↓ 建任务（DB: eval_task，状态 CREATED）
  ↓ 读 PRD 全文并计算行号（documents）
  ↓ Agent A plan                      → eval_domain（多条）
  ↓ Agent A author × N（并行 4）        → eval_rubric（每领域一行，JSONB）
  ↓ 契约校验（失败重试 2 次；仍失败 → 任务 FAILED，落错误信息）
  ↓ 人工确认/编辑检查点（可选，前端可改 rubric JSON）  ← 平台比 CLI 多出来的价值
  ↓ Agent B judge × N（并行 4）        → eval_report（每领域一行）
  ↓ 契约校验 + 聚合计分                → eval_task.score / pass_count / fail_count
  ↓ 前端展示：领域 → 检查点 → pass/fail → 证据行号（点击跳到候选原文）
```

状态机：`CREATED → PLANNING → AUTHORING → RUBRIC_READY → JUDGING → DONE`，任一步失败 → `FAILED`（保留已产出的中间结果，支持从失败步重跑）。

## 7. 落地顺序建议

1. 先在 `main/resources/prompts` 下把 prompt 调通（用 OpenAI 兼容网关手工跑一条 PRD）；
2. 加 DTO + 校验器，用同一 PRD 跑通 `plan → author` 全流程，比较产出的检查点数与 `sdd-benchmark` 的 189 条是否可比；
3. 加 `judge`，用 `cases/001-ehs-management-system` 回归，人工对 20 条看一致率；
4. 最后接前端与任务编排。
