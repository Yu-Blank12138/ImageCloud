package com.blank.imagecloud.constant;

/**
 * AI 改图支持的功能类型。
 * 新增功能时同步补充数据库 CHECK 约束、点数配置与前端功能卡片。
 */
public enum AiEditFeature {

    /** 扩图：按方向扩展画布并智能补齐画面内容。 */
    EXPAND,

    /** 抠图：分割主体并输出透明底 PNG。 */
    MATTING,

    /** 局部消除：按涂抹区域重绘，用于去水印、去路人、去杂物。 */
    INPAINT
}
