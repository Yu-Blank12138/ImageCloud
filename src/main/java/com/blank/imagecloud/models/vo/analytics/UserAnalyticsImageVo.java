package com.blank.imagecloud.models.vo.analytics;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 数据看板中的图片卡片，用于收藏榜与最近上传列表。
 */
@Getter
@Setter
@Schema(description = "数据看板图片卡片")
public class UserAnalyticsImageVo {

    @Schema(description = "图片 ID")
    private Long id;

    @Schema(description = "图片展示名称")
    private String name;

    @Schema(description = "展示用缩略图地址，未生成压缩图时为空", nullable = true)
    private String thumbnailUrl;

    @Schema(description = "原图长期访问地址，缩略图缺失时用于回退展示")
    private String originalUrl;

    @Schema(description = "该图片收到的收藏数量，最近上传列表不返回该字段", nullable = true)
    private Long favoriteCount;

    @Schema(description = "图片创建时间，收藏榜不返回该字段", type = "string", format = "local-date-time",
            nullable = true)
    private LocalDateTime createdAt;
}
