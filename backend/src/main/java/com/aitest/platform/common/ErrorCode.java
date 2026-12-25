package com.aitest.platform.common;

import org.springframework.http.HttpStatus;

/**
 * 业务错误码与 HTTP 状态映射。
 */
public enum ErrorCode {

    BAD_REQUEST(40000, HttpStatus.BAD_REQUEST, "请求参数错误"),
    UNAUTHORIZED(40100, HttpStatus.UNAUTHORIZED, "未登录或登录已过期"),
    INVALID_CREDENTIALS(40101, HttpStatus.UNAUTHORIZED, "用户名或密码错误"),
    TOKEN_INVALID(40102, HttpStatus.UNAUTHORIZED, "Token 无效"),
    TOKEN_EXPIRED(40103, HttpStatus.UNAUTHORIZED, "Token 已过期"),
    ACCOUNT_DISABLED(40104, HttpStatus.UNAUTHORIZED, "账号已被禁用"),
    FORBIDDEN(40300, HttpStatus.FORBIDDEN, "无权限访问"),
    NOT_FOUND(40400, HttpStatus.NOT_FOUND, "资源不存在"),
    CONFLICT(40900, HttpStatus.CONFLICT, "资源已存在"),
    INTERNAL_ERROR(50000, HttpStatus.INTERNAL_SERVER_ERROR, "服务器内部错误");

    private final int code;
    private final HttpStatus httpStatus;
    private final String message;

    ErrorCode(int code, HttpStatus httpStatus, String message) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.message = message;
    }

    public int getCode() {
        return code;
    }

    public HttpStatus getHttpStatus() {
        return httpStatus;
    }

    public String getMessage() {
        return message;
    }
}
