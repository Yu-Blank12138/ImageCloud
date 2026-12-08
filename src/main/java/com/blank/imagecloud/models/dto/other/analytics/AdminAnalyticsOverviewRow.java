package com.blank.imagecloud.models.dto.other.analytics;

import lombok.Getter;
import lombok.Setter;

/**
 * 管理端图片全局概览聚合行，统计范围为全部未删除图片。
 */
@Getter
@Setter
public class AdminAnalyticsOverviewRow {

    /** 图片总数，包含公共图库与空间图片。 */
    private Long totalImages;

    /** 公共图库图片数，即未归属空间且审核通过的图片。 */
    private Long galleryImages;

    /** 公共图库待审核图片数。 */
    private Long pendingCount;

    /** 公共图库审核不通过图片数。 */
    private Long rejectedCount;

    /** 公共图库原图占用字节数。 */
    private Long galleryBytes;
}
