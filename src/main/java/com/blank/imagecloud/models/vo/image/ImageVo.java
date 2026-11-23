package com.blank.imagecloud.models.vo.image;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.List;

/** 用户可见的图片信息，仅包含允许公开的字段。 */
@Getter
@Setter
@Schema(description = "用户图片信息，不含审核及内部管理字段")
public class ImageVo {
    @Schema(description = "图片 ID", example = "7")
    Long id;

    @Schema(description = "上传者公开摘要，账号已注销时为空", nullable = true)
    ImageUploaderVo uploader;

    @Schema(description = "图片展示名称", example = "海边日落")
    String name;

    @Schema(description = "图片说明", nullable = true)
    String description;

    @Schema(description = "图片大分类", nullable = true)
    String category;

    @Schema(description = "标签列表，无标签时为空数组")
    List<String> tags;

    @Schema(description = "原图长期访问地址，可直接访问原图")
    String originalUrl;

    @Schema(description = "展示用压缩图长期访问地址，可直接用于列表展示", nullable = true)
    String thumbnailUrl;

    @Schema(description = "原图实际格式，小写", example = "jpeg")
    String format;

    @Schema(description = "原图大小，单位字节")
    Long fileSize;

    @Schema(description = "原图宽度，单位像素")
    Integer width;

    @Schema(description = "原图高度，单位像素")
    Integer height;

    @Schema(description = "VIP 查看限制，0 无限制，1 仅有效 VIP 可查看")
    Integer vipOnly;

    @Schema(description = "图片浏览量")
    Integer viewCount;

    @Schema(description = "创建时间，使用本地日期时间", type = "string", format = "local-date-time")
    LocalDateTime createdAt;
}
