package com.aitest.platform.oplog;

/** 操作记录里的任务类型 / 动作 / 结果常量与中文标签。 */
public final class OperationActions {

    public static final String TASK_TESTCASE = "TESTCASE";
    public static final String TASK_ACCEPTANCE = "ACCEPTANCE";
    public static final String TASK_TESTRUN = "TESTRUN";

    public static final String CREATE = "CREATE";
    public static final String PLAN = "PLAN";
    public static final String AUTHOR = "AUTHOR";
    public static final String CONFIRM = "CONFIRM";
    public static final String DISCARD = "DISCARD";
    public static final String TOPOLOGY = "TOPOLOGY";
    public static final String RUN = "RUN";
    public static final String LEGACY = "LEGACY";

    public static final String SUCCESS = "SUCCESS";
    public static final String FAILED = "FAILED";

    private OperationActions() {
    }

    public static String label(String taskType, String action) {
        if (action == null) {
            return "";
        }
        return switch (action) {
            case CREATE -> "创建任务";
            case PLAN -> TASK_ACCEPTANCE.equals(taskType) ? "拆分验收点" : "拆分需求点";
            case AUTHOR -> TASK_ACCEPTANCE.equals(taskType) ? "生成验收用例" : "生成测试用例";
            case CONFIRM -> "确认用例入库";
            case DISCARD -> "丢弃暂存用例";
            case TOPOLOGY -> "分析依赖关系";
            case RUN -> "执行用例";
            case LEGACY -> "历史状态";
            default -> action;
        };
    }
}
