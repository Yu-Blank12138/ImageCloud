package com.blank.imagecloud.models.dto.other;

import com.blank.imagecloud.constant.AiEditFeature;
import lombok.Getter;
import lombok.Setter;
import org.springframework.web.multipart.MultipartFile;

/**
 * 服务层内部使用的 AI 改图请求载体。
 * 由控制器从 multipart 参数组装，不直接绑定 HTTP 请求。
 */
@Getter
@Setter
public class AiEditRequest {

    /** 功能类型。 */
    private AiEditFeature feature;

    /** 待处理的原图。 */
    private MultipartFile file;

    /** 涂抹图，仅局部消除功能必填。 */
    private MultipartFile mask;

    /** 提示词，扩图与消除可为空，服务端会补默认值。 */
    private String prompt;

    /** 扩图方向，ALL 四周、HORIZONTAL 左右、VERTICAL 上下，仅扩图使用。 */
    private String expandDirection;

    /** 扩图比例，范围 1.05 到 2.0，仅扩图使用。 */
    private Double expandScale;
}
