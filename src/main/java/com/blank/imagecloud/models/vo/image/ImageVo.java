package com.blank.imagecloud.models.vo.image;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

/** 公共图库列表卡片信息，仅包含列表渲染所需的最小字段。 */
@Getter
@Setter
@Schema(description = "公共图库列表卡片信息，仅含列表展示字段")
public class ImageVo {
    @Schema(description = "图片 ID", example = "7")
    Long id;

    @Schema(description = "图片展示名称", example = "海边日落")
    String name;

    @Schema(description = "图片分类列表，至少包含一个元素，无主题时为「其它」")
    List<String> categories;

    @Schema(description = "展示用缩略图地址，未生成压缩图时为空", nullable = true)
    String thumbnailUrl;

    @Schema(description = "原图宽度，单位像素，用于列表按原始比例排版")
    Integer width;

    @Schema(description = "原图高度，单位像素，用于列表按原始比例排版")
    Integer height;

    @Schema(description = "VIP 下载限制，0 无限制，1 仅有效 VIP 可下载")
    Integer vipOnly;

    @Schema(description = "当前登录用户是否已收藏该图片", requiredMode = Schema.RequiredMode.REQUIRED)
    Boolean favorited = false;
}
