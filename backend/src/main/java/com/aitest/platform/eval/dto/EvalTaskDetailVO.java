package com.aitest.platform.eval.dto;

import java.util.List;

public record EvalTaskDetailVO(EvalTaskVO task, String prdText, List<EvalDomainVO> domains) {
}
