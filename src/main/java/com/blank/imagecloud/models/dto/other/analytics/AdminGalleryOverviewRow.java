package com.blank.imagecloud.models.dto.other.analytics;

import lombok.Getter;
import lombok.Setter;

/**
 * 管理端公共图库概览聚合行，统计范围为未归属空间的全部未删除图片。
 */
@Getter
@Setter
public class AdminGalleryOverviewRow {

    /** 公共图库图片总数。 */
    private Long imageTotal;

    /** 审核通过数量。 */
    private Long approvedCount;

    /** 待审核数量。 */
    private Long pendingCount;

    /** 审核不通过数量。 */
    private Long rejectedCount;

    /** 公共图库原图占用字节数。 */
    private Long galleryBytes;

    /** 平均审核耗时秒数，无已审核图片时为空。 */
    private Double averageAuditSeconds;
}
