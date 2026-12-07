package com.blank.imagecloud.constant;

/**
 * AI 改图的固定参数与临时存储路径。
 * 所有中间产物只写入 {@link #TMP_PREFIX} 前缀，不进入图片主表与空间容量统计。
 */
public final class AiEditConstant {

    /** 临时对象总前缀，建议在 COS 控制台为该前缀配置 24 小时生命周期规则。 */
    public static final String TMP_PREFIX = "ai-tmp/";

    /** 输入图临时前缀。 */
    public static final String INPUT_PREFIX = TMP_PREFIX + "input/";

    /** 涂抹图临时前缀。 */
    public static final String MASK_PREFIX = TMP_PREFIX + "mask/";

    /** 结果图临时前缀。 */
    public static final String RESULT_PREFIX = TMP_PREFIX + "result/";

    /** 单次提交的提示词最大长度，与厂商限制保持一致。 */
    public static final int MAX_PROMPT_LENGTH = 800;

    /** 扩图比例下限，低于该值基本看不出变化。 */
    public static final double MIN_EXPAND_SCALE = 1.05;

    /** 扩图比例上限，与万相 expand 的取值范围一致。 */
    public static final double MAX_EXPAND_SCALE = 2.0;

    /** 扩图默认提示词，要求延续原图风格与光线。 */
    public static final String DEFAULT_EXPAND_PROMPT = "自然延伸画面内容，保持原有风格、光线与透视关系";

    /**
     * 局部消除默认提示词。
     * 主流局部重绘模型只按正向描述渲染蒙版区域，因此这里描述"填补成什么"，不描述"删掉什么"，
     * 并刻意避免出现阴影、残影、轮廓等词汇，防止模型把这些词当成需要生成的内容。
     */
    public static final String DEFAULT_INPAINT_PROMPT = "将该区域补全为周围环境的自然延伸，"
            + "保持原有的光照方向、色彩、纹理和透视关系，填充结果与周边无缝衔接、干净自然";

    /** 抠图任务展示用提示词，不提交给模型。 */
    public static final String DEFAULT_MATTING_PROMPT = "提取图片主体并移除背景";

    private AiEditConstant() {
    }
}
