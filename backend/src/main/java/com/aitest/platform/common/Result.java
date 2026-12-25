package com.aitest.platform.common;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * 统一响应包装。code == 0 表示成功，其余为业务错误码。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Result<T>(int code, String message, T data, long timestamp) {

    public static <T> Result<T> ok(T data) {
        return new Result<>(0, "success", data, Instant.now().toEpochMilli());
    }

    public static Result<Void> ok() {
        return ok(null);
    }

    public static <T> Result<T> error(int code, String message) {
        return new Result<>(code, message, null, Instant.now().toEpochMilli());
    }
}
