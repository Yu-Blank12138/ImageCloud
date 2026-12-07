package com.blank.imagecloud.models.vo.image;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 我的收藏列表项，在公共卡片字段基础上附带上传者摘要与收藏时间；失效图片降级为仅含快照标题的占位项。 */
@Getter
@Setter
@Schema(description = "我的收藏列表项")
public class FavoriteImageVo extends ImageVo {

    @Schema(description = "图片是否仍可查看；false 表示已删除或未过审，仅 id、name、favoritedAt 有值",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private Boolean available = true;

    @Schema(description = "图片上传者；账号不存在或已注销时为空", nullable = true)
    private ImageUploaderVo uploader;

    @Schema(description = "收藏时间")
    private LocalDateTime favoritedAt;
}