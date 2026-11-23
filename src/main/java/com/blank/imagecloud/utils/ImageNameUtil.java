package com.blank.imagecloud.utils;

import com.blank.imagecloud.common.ThrowUtils;
import com.blank.imagecloud.constant.ImageConstant;
import com.blank.imagecloud.exception.ErrorCode;

/**
 * 图片名称校验工具。
 * 名称总长度受数据库列宽限制，中文标题额外限制汉字数量，避免中文显示过长。
 */
public final class ImageNameUtil {

    private ImageNameUtil() {
    }

    /**
     * 校验图片名称：不能为空，总长度不超过上限，且汉字数量不超过中文上限。
     *
     * @param name 待校验的图片名称
     */
    public static void validate(String name) {
        String value = TextUtils.stripToNull(name);
        ThrowUtils.throwIf(value == null, ErrorCode.VALIDATION_FAILED, "图片名称不能为空");
        ThrowUtils.throwIf(value.codePointCount(0, value.length()) > ImageConstant.NAME_MAX_LENGTH
                        || countHan(value) > ImageConstant.NAME_CJK_MAX_LENGTH,
                ErrorCode.VALIDATION_FAILED,
                "图片名称最多 " + ImageConstant.NAME_MAX_LENGTH + " 个字符，中文最多 "
                        + ImageConstant.NAME_CJK_MAX_LENGTH + " 个字");
    }

    /**
     * 统计文本中的汉字数量，覆盖基本区与扩展区，避免只按码点区间漏算生僻字。
     *
     * @param value 待统计的文本
     * @return 汉字码点个数
     */
    private static long countHan(String value) {
        return value.codePoints()
                .filter(codePoint -> Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN)
                .count();
    }
}
