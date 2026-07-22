package com.aiia.response;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 统一响应码枚举
 */
@Getter
@AllArgsConstructor
public enum ResultCode {

    SUCCESS(200, "操作成功"),
    PARAM_ERROR(400, "参数错误"),
    NOT_FOUND(404, "资源不存在"),
    FILE_TOO_LARGE(413, "文件大小超出限制"),
    FILE_TYPE_UNSUPPORTED(415, "不支持的文件类型"),
    SYSTEM_ERROR(500, "系统内部错误"),
    PGVECTOR_ERROR(5001, "向量库操作失败"),
    LLM_ERROR(5002, "大模型调用失败"),
    DOCUMENT_READ_ERROR(5003, "文档解析失败");

    private final int code;
    private final String message;
}
