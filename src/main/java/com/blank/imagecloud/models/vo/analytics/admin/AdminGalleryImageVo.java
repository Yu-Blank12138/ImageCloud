package com.blank.imagecloud.models.vo.analytics.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

/**
 * 公共图库榜单中的图片卡片。
 */
@Getter
@Setter
@Schema(description = "公共图库榜单图片")
public class AdminGalleryImageVo {

    @Schema(description = "图片 ID")
    private Long id;

    @Schema(description = "图片名称")
    private String name;

    @Schema(description = "缩略图长期访问地址")
    private String thumbnailUrl;

    @Schema(description = "原图长期访问地址")
    private String originalUrl;

    @Schema(description = "收藏数量")
    private Long favoriteCount;
}
