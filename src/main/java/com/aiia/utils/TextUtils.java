package com.aiia.utils;

/**
 * 文本工具方法
 */
public final class TextUtils {

    private TextUtils() {
        // 工具类，禁止实例化
    }

    /**
     * 截断文本至指定长度，超长时追加 {@code "..."}。
     *
     * @param text   原始文本
     * @param maxLen 最大字符数
     * @return 截断后的文本；text 为 null 时返回空串
     */
    public static String truncate(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        return text.length() > maxLen ? text.substring(0, maxLen) + "..." : text;
    }
}
