package com.blank.imagecloud.models.dto.other.ai;

import com.blank.imagecloud.constant.AiEditFeature;
import lombok.Getter;
import lombok.Setter;

/**
 * 厂商图像编辑请求参数，由服务层根据任务记录组装。
 */
@Getter
@Setter
public class AiImageEditCommand {

    /** 功能类型。 */
    private AiEditFeature feature;

    /** 输入图在对象存储中的临时对象键。 */
    private String inputObjectKey;

    /** 涂抹图在对象存储中的临时对象键，仅局部消除使用。 */
    private String maskObjectKey;

    /** 输入图公网访问地址。 */
    private String baseImageUrl;

    /** 涂抹图公网访问地址，仅局部消除使用。 */
    private String maskImageUrl;

    /** 提交给模型的提示词。 */
    private String prompt;

    /** 向上扩展比例。 */
    private double topScale = 1.0;

    /** 向下扩展比例。 */
    private double bottomScale = 1.0;

    /** 向左扩展比例。 */
    private double leftScale = 1.0;

    /** 向右扩展比例。 */
    private double rightScale = 1.0;
}
