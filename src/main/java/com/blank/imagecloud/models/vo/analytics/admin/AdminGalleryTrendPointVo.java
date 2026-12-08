package com.blank.imagecloud.models.vo.analytics.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

/**
 * 公共图库趋势的单日数据点，同时包含新增与审核量。
 */
@Getter
@Setter
@Schema(description = "公共图库趋势单日数据点")
public class AdminGalleryTrendPointVo {

    @Schema(description = "统计日期，格式 yyyy-MM-dd", example = "2026-12-08")
    private String date;

    @Schema(description = "当日新增图库图片数")
    private Long uploadCount;

    @Schema(description = "当日新增图片字节数")
    private Long uploadBytes;

    @Schema(description = "当日审核完成数量")
    private Long auditCount;
}
