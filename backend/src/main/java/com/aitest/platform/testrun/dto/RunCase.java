package com.aitest.platform.testrun.dto;

import java.util.List;

/** cases.md 里的一条用例（6 列）。 */
public record RunCase(
        String id,
        String title,
        String priority,
        String precondition,
        List<String> steps,
        String expected) {
}
