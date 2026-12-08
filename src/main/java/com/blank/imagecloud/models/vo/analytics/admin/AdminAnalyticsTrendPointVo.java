package com.blank.imagecloud.models.vo.analytics.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

/**
 * 管理端概览趋势的单日数据点，同时包含图片上传与用户新增。
 */
@Getter
@Setter
@Schema(description = "管理端概览趋势单日数据点")
public class AdminAnalyticsTrendPointVo {

    @Schema(description = "统计日期，格式 yyyy-MM-dd", example = "2026-12-08")
    private String date;

    @Schema(description = "当日上传图片张数")
    private Long uploadCount;

    @Schema(description = "当日上传原图字节数")
    private Long uploadBytes;

    @Schema(description = "当日新增用户数")
    private Long newUserCount;
}
