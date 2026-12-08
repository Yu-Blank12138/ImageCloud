package com.blank.imagecloud.models.dto.other.analytics;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;

/**
 * 管理端公共图库按日趋势的聚合行，上传与审核查询各填充对应字段。
 */
@Getter
@Setter
public class AdminGalleryTrendRow {

    /** 统计日期。 */
    private LocalDate statDate;

    /** 当日新增图库图片数，仅上传查询填充。 */
    private Long uploadCount;

    /** 当日新增图片字节数，仅上传查询填充。 */
    private Long uploadBytes;

    /** 当日审核完成数量，仅审核查询填充。 */
    private Long auditCount;
}
