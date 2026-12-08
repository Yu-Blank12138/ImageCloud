package com.blank.imagecloud.models.dto.other.analytics;

import lombok.Getter;
import lombok.Setter;

/**
 * 管理端上传行为汇总行，统计指定时间范围内的上传规模与平均尺寸。
 */
@Getter
@Setter
public class AdminUploadSummaryRow {

    /** 上传图片总数。 */
    private Long uploadCount;

    /** 上传原图字节数之和。 */
    private Long uploadBytes;

    /** 平均宽度，像素。 */
    private Double averageWidth;

    /** 平均高度，像素。 */
    private Double averageHeight;
}
