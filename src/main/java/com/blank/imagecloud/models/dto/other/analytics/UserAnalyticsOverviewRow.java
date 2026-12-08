package com.blank.imagecloud.models.dto.other.analytics;

import lombok.Getter;
import lombok.Setter;

/**
 * 个人数据概览聚合行，单次扫描当前用户未删除图片得到各项计数。
 * 仅用于服务内部组装，不直接返回给前端。
 */
@Getter
@Setter
public class UserAnalyticsOverviewRow {

    /** 本人未删除图片总数。 */
    private Long totalImages;

    /** 其中未归属空间（公共图库）的图片数。 */
    private Long galleryImages;

    /** 其中归属空间的图片数。 */
    private Long spaceImages;

    /** 本人未删除图片的原图字节数之和。 */
    private Long totalBytes;

    /** 审核通过的图片数。 */
    private Long approvedCount;

    /** 审核不通过的图片数。 */
    private Long rejectedCount;

    /** 待审核的图片数。 */
    private Long pendingCount;

    /** 由管理员批量导入写入来源地址的图片数。 */
    private Long importedCount;
}
