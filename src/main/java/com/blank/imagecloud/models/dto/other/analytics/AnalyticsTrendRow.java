package com.blank.imagecloud.models.dto.other.analytics;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;

/**
 * 按日聚合的上传趋势行，仅统计指定时间范围内的未删除图片。
 * 仅用于服务内部组装，缺失日期由服务层补零。
 */
@Getter
@Setter
public class AnalyticsTrendRow {

    /** 统计日期，按数据库本地日期分组。 */
    private LocalDate statDate;

    /** 当日上传张数。 */
    private Long uploadCount;

    /** 当日上传原图字节数之和。 */
    private Long uploadBytes;
}
