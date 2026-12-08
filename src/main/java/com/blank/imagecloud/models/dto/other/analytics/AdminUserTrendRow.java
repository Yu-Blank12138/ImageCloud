package com.blank.imagecloud.models.dto.other.analytics;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;

/**
 * 管理端用户按日增长趋势的聚合行。
 */
@Getter
@Setter
public class AdminUserTrendRow {

    /** 统计日期，由数据库按本地日期分组得到。 */
    private LocalDate statDate;

    /** 当日新增用户数。 */
    private Long userCount;
}
