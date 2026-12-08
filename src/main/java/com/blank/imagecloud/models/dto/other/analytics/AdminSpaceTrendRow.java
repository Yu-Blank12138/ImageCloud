package com.blank.imagecloud.models.dto.other.analytics;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;

/**
 * 管理端空间按日新建趋势的聚合行。
 */
@Getter
@Setter
public class AdminSpaceTrendRow {

    /** 统计日期。 */
    private LocalDate statDate;

    /** 当日新建空间数。 */
    private Long spaceCount;
}
