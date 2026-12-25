package com.aitest.platform.agent.testcase.dto;

import java.util.List;

/**
 * 标题定向改写的结果：只返回需要改写的用例编号与新标题。
 */
public record TitleFixSet(List<Fix> titles) {

    public record Fix(String id, String title) {
    }
}
