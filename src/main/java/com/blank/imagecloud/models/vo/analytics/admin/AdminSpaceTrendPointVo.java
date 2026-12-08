package com.blank.imagecloud.models.vo.analytics.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

/**
 * 空间增长趋势的单日数据点。
 */
@Getter
@Setter
@Schema(description = "空间增长趋势单日数据点")
public class AdminSpaceTrendPointVo {

    @Schema(description = "统计日期，格式 yyyy-MM-dd", example = "2026-12-08")
    private String date;

    @Schema(description = "当日新建空间数")
    private Long spaceCount;
}
