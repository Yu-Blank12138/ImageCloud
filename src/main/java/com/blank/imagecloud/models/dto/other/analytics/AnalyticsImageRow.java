package com.blank.imagecloud.models.dto.other.analytics;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 个人数据看板中的图片行，用于收藏榜与最近上传列表。
 * 仅包含展示所需字段，缩略图访问地址由服务层拼接。
 */
@Getter
@Setter
public class AnalyticsImageRow {

    /** 图片 ID。 */
    private Long id;

    /** 图片展示名称。 */
    private String name;

    /** 展示用缩略图对象键，尚未生成时为空。 */
    private String thumbnailObjectKey;

    /** 原图对象键，用于缩略图缺失时回退展示。 */
    private String originalObjectKey;

    /** 该图片收到的收藏数量，最近上传列表不查询时为空。 */
    private Long favoriteCount;

    /** 图片创建时间，收藏榜不查询时为空。 */
    private LocalDateTime createdAt;
}
