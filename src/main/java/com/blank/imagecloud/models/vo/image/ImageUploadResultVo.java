package com.blank.imagecloud.models.vo.image;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

/** 独立上传后返回的访问地址与图片属性，供创建或替换图片时原样回传。 */
@Getter
@Setter
@Schema(description = "图片上传结果")
public class ImageUploadResultVo {

    /**
     * 原图长期公开访问地址，创建或替换图片时原样作为 imageUrl 提交。
     */
    @Schema(description = "原图公开访问地址")
    private String imageUrl;

    /**
     * 压缩图长期公开访问地址，用于列表和预览展示。
     */
    @Schema(description = "压缩图公开访问地址")
    private String thumbnailUrl;

    /**
     * 上传文件的原始名称，最多 255 个字符。
     */
    @Schema(description = "上传文件原始名称", nullable = true)
    private String originalFilename;

    /**
     * 原图文件大小，单位字节。
     */
    @Schema(description = "原图大小，单位字节")
    private Long fileSize;

    /**
     * 数据万象识别的实际图片格式，统一为小写。
     */
    @Schema(description = "实际图片格式，小写", example = "jpeg")
    private String format;

    /**
     * 原图宽度，单位像素。
     */
    @Schema(description = "图片宽度，单位像素")
    private Integer width;

    /**
     * 原图高度，单位像素。
     */
    @Schema(description = "图片高度，单位像素")
    private Integer height;

    /**
     * 数据万象识别的图片主色调，格式为 0xRRGGBB，创建图片时随 imageMeta 原样回传。
     */
    @Schema(description = "图片主色调，格式 0xRRGGBB", example = "0xa18454", nullable = true)
    private String ave;

    /** 上传者、原图 URL 和图片属性的服务端签名，用户或管理员创建图片时原样回传。 */
    @Schema(description = "上传结果签名，创建图片时随 imageUrl 与 imageMeta 原样提交")
    private String signature;

}
