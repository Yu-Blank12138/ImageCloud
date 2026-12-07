package com.blank.imagecloud.models.vo.image;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.List;

/** 公共图片详情，按当前用户权益决定是否下发原图地址。 */
@Getter
@Setter
@Schema(description = "公共图片详情，无下载权益时不返回原图地址")
public class ImageDetailVo {
    @Schema(description = "图片 ID", example = "7")
    Long id;

    @Schema(description = "上传者公开摘要，账号已注销时为空", nullable = true)
    ImageUploaderVo uploader;

    @Schema(description = "图片展示名称", example = "海边日落")
    String name;

    @Schema(description = "图片说明", nullable = true)
    String description;

    @Schema(description = "图片分类列表，至少包含一个元素，无主题时为「其它」")
    List<String> categories;

    @Schema(description = "标签列表，无标签时为空数组")
    List<String> tags;

    @Schema(description = "详情展示图长期地址，优先指向已存储的压缩图，始终可用")
    String previewUrl;

    @Schema(description = "原图长期访问地址，无下载权益时为空", nullable = true)
    String originalUrl;

    @Schema(description = "当前用户是否可下载原图")
    Boolean downloadable;

    @Schema(description = "原图实际格式，小写", example = "jpeg")
    String format;

    @Schema(description = "原图大小，单位字节")
    Long fileSize;

    @Schema(description = "原图宽度，单位像素")
    Integer width;

    @Schema(description = "原图高度，单位像素")
    Integer height;

    @Schema(description = "VIP 下载限制，0 无限制，1 仅有效 VIP 可下载")
    Integer vipOnly;

    @Schema(description = "图片浏览量")
    Integer viewCount;

    @Schema(description = "创建时间，使用本地日期时间", type = "string", format = "local-date-time")
    LocalDateTime createdAt;

    @Schema(description = "所属空间 ID，公共图库图片为空", nullable = true)
    Long spaceId;

    @Schema(description = "当前用户是否可编辑或删除该图片，仅空间图片可能为 true")
    Boolean editable;
}
