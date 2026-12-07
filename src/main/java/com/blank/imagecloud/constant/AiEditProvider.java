package com.blank.imagecloud.constant;

/**
 * AI 改图的模型厂商。
 * 扩图与局部消除走百炼万相，抠图走腾讯云数据万象以复用现有 COS 密钥。
 */
public enum AiEditProvider {

    /** 阿里云百炼万相通用图像编辑。 */
    DASHSCOPE,

    /** 腾讯云数据万象智能抠图。 */
    COS_CI
}
