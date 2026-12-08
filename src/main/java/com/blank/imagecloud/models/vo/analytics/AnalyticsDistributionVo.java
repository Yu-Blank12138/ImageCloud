package com.blank.imagecloud.models.vo.analytics;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

/**
 * 通用分布项，用于分类、格式、审核状态、来源与文件大小区间。
 */
@Getter
@Setter
@Schema(description = "分布项")
public class AnalyticsDistributionVo {

    @Schema(description = "维度名称")
    private String name;

    @Schema(description = "数量")
    private Long value;
}
