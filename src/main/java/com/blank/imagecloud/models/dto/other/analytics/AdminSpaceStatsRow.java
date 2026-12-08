package com.blank.imagecloud.models.dto.other.analytics;

import lombok.Getter;
import lombok.Setter;

/**
 * 管理端空间全局统计聚合行，统计范围为全部未删除空间。
 */
@Getter
@Setter
public class AdminSpaceStatsRow {

    /** 空间总数。 */
    private Long spaceTotal;

    /** 个人空间数量。 */
    private Long personalTotal;

    /** 团队空间数量。 */
    private Long teamTotal;

    /** 已用容量字节数之和，包含不限容量空间。 */
    private Long usedBytes;

    /** 有限容量空间的容量上限字节数之和。 */
    private Long capacityBytes;

    /** 有限容量空间的已用容量字节数之和。 */
    private Long limitedUsedBytes;

    /** 不限容量空间数量。 */
    private Long unlimitedCount;

    /** 空置空间数量，即图片数为零。 */
    private Long emptyCount;

    /** 接近上限空间数量，即有限容量且使用率达到 80%。 */
    private Long nearLimitCount;
}
