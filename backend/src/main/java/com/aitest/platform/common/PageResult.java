package com.aitest.platform.common;

import org.springframework.data.domain.Page;

import java.util.List;

/**
 * 分页结果，page 从 1 开始。
 */
public record PageResult<T>(List<T> items, long total, int page, int size, int totalPages) {

    public static <T> PageResult<T> of(Page<T> page) {
        return new PageResult<>(
                page.getContent(),
                page.getTotalElements(),
                page.getNumber() + 1,
                page.getSize(),
                page.getTotalPages()
        );
    }
}
