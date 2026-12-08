package com.blank.imagecloud.models.vo.analytics.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

/**
 * 用户增长趋势的单日数据点。
 */
@Getter
@Setter
@Schema(description = "用户增长趋势单日数据点")
public class AdminUserTrendPointVo {

    @Schema(description = "统计日期，格式 yyyy-MM-dd", example = "2026-12-08")
    private String date;

    @Schema(description = "当日新增用户数")
    private Long newUserCount;
}
