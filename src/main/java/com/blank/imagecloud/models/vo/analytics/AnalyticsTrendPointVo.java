package com.blank.imagecloud.models.vo.analytics;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

/**
 * 上传趋势的单日数据点，日期使用本地日期字符串。
 */
@Getter
@Setter
@Schema(description = "上传趋势单日数据点")
public class AnalyticsTrendPointVo {

    @Schema(description = "统计日期，格式 yyyy-MM-dd", example = "2026-12-08")
    private String date;

    @Schema(description = "当日上传张数")
    private Long uploadCount;

    @Schema(description = "当日上传原图字节数")
    private Long uploadBytes;
}
