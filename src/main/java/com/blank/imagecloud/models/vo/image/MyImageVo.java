package com.blank.imagecloud.models.vo.image;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 我的图库中的图片信息，在公开字段基础上附加本人可见的审核状态与审核信息。
 */
@Getter
@Setter
@Schema(description = "我上传的图片信息，包含审核状态与审核信息")
public class MyImageVo {

    @Schema(description = "图片 ID", example = "7")
    Long id;

    @Schema(description = "图片展示名称", example = "海边日落")
    String name;

    @Schema(description = "图片说明", nullable = true)
    String description;

    @Schema(description = "图片分类列表，至少包含一个元素，无主题时为「其它」")
    List<String> categories;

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

    @Schema(description = "审核状态，0 待审核，1 已通过，2 未通过", allowableValues = {"0", "1", "2"})
    Integer auditStatus;

    @Schema(description = "审核信息，未审核时为空", nullable = true)
    String auditMessage;

    @Schema(description = "创建时间，使用本地日期时间", type = "string", format = "local-date-time")
    LocalDateTime createdAt;

    @Schema(description = "用户最近一次主动编辑时间，使用本地日期时间，初始为创建时间", type = "string",
            format = "local-date-time", nullable = true)
    LocalDateTime editTime;
}
