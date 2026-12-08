package com.blank.imagecloud.models.dto.other.analytics;

import lombok.Getter;
import lombok.Setter;

/**
 * 管理端空间全局概览聚合行，统计范围为全部未删除空间。
 */
@Getter
@Setter
public class AdminSpaceOverviewRow {

    /** 空间总数。 */
    private Long spaceTotal;

    /** 空间已用容量字节数之和。 */
    private Long usedBytes;
}
