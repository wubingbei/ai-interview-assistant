package com.aiia.utils;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;

/**
 * JSON 文本解析工具 —— 从 LLM 返回的混合文本中提取 JSON 对象/数组。
 * <p>
 * 统一 {@code InterviewServiceImpl}、{@code DocumentServiceImpl}、{@code QuestionBankServiceImpl}
 * 三处重复的提取逻辑。
 * </p>
 */
public final class JsonParseUtils {

    private JsonParseUtils() {
        // 工具类，禁止实例化
    }

    /**
     * 从文本中提取第一个 JSON 对象 {@code {...}}。
     *
     * @param text 原始文本（可能包含 markdown 代码块、额外说明文字）
     * @return 提取出的 JSON 对象字符串；未找到时返回原文本
     */
    public static String extractJsonObject(String text) {
        if (text == null || text.isBlank()) {
            return text;
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return text.substring(start, end + 1);
        }
        return text;
    }

    /**
     * 从文本中提取第一个 JSON 数组 {@code [...]}。
     *
     * @param text 原始文本
     * @return 提取出的 JSON 数组字符串；未找到时返回 {@code null}
     */
    public static String extractJsonArray(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        int start = text.indexOf('[');
        int end = text.lastIndexOf(']');
        if (start >= 0 && end > start) {
            return text.substring(start, end + 1);
        }
        return null;
    }

    /**
     * 将字符串解析为 JSON 数组节点。解析失败返回 {@code null}。
     *
     * @param text         原始文本
     * @param objectMapper Jackson ObjectMapper
     * @return JsonNode 数组节点；文本为空或非数组时返回 {@code null}
     */
    public static JsonNode parseJsonArray(String text, ObjectMapper objectMapper) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(text.trim());
            if (node.isArray()) {
                return node;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /**
     * 从 JsonNode 中读取指定字段的字符串列表。
     *
     * @param node  JSON 节点
     * @param field 字段名
     * @return 字符串列表，字段不存在或非数组时返回空列表
     */
    public static List<String> readStringList(JsonNode node, String field) {
        List<String> list = new ArrayList<>();
        if (node.has(field) && node.get(field).isArray()) {
            node.get(field).forEach(item -> list.add(item.asText()));
        }
        return list;
    }
}
