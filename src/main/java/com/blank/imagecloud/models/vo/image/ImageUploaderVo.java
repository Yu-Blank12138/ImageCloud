package com.blank.imagecloud.models.vo.image;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;

/** 公共图片内嵌的上传者公开摘要，仅用于展示与跳转主页。 */
@Value
@Schema(description = "图片上传者公开摘要")
public class ImageUploaderVo {
    @Schema(description = "上传用户 ID，用于跳转个人主页", example = "42")
    Long id;

    @Schema(description = "用户昵称", nullable = true)
    String displayName;

    @Schema(description = "可长期访问的固定头像地址，未提供头像时为空", nullable = true)
    String avatarUrl;
}
