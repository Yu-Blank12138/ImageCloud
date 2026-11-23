package com.blank.imagecloud.utils;

import org.springframework.util.StringUtils;

/**
 * 文本处理工具，按字符码点截断，避免把 emoji 等代理对截成半个字符。
 */
public final class TextUtils {

    private TextUtils() {
    }

    /**
     * 按字符码点截断字符串，不会切断代理对。
     *
     * @param value 原始字符串，可为 null
     * @param maxCodePoints 允许保留的最大码点数
     * @return 截断后的字符串，原值为 null 时返回 null
     */
    public static String truncateByCodePoints(String value, int maxCodePoints) {
        if (value == null || maxCodePoints <= 0) {
            return value;
        }
        if (value.codePointCount(0, value.length()) <= maxCodePoints) {
            return value;
        }
        return value.substring(0, value.offsetByCodePoints(0, maxCodePoints));
    }

    /**
     * 去除首尾空白，空白字符串转为 null。
     *
     * @param value 原始字符串，可为 null
     * @return 处理后的字符串或 null
     */
    public static String stripToNull(String value) {
        return StringUtils.hasText(value) ? value.strip() : null;
    }
}
