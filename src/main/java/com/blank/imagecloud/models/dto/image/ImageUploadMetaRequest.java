package com.blank.imagecloud.models.dto.image;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.util.Locale;

/**
 * 上传接口随图片返回的属性，创建或替换图片时原样回传。
 * 服务端据此直接写入图片信息，无需再次访问对象存储读取元数据。
 */
@Getter
@Setter
@Schema(description = "上传接口返回的图片属性")
public class ImageUploadMetaRequest {

    /**
     * 原图宽度，单位像素，必须大于零。
     */
    @NotNull
    @Min(1)
    @Schema(description = "图片宽度，单位像素", example = "1920")
    private Integer width;

    /**
     * 原图高度，单位像素，必须大于零。
     */
    @NotNull
    @Min(1)
    @Schema(description = "图片高度，单位像素", example = "1080")
    private Integer height;

    /**
     * 数据万象识别的实际格式，统一为小写。
     */
    @NotBlank
    @Pattern(regexp = "jpg|jpeg|png|webp|gif|bmp|tif|tiff")
    @Schema(description = "实际图片格式，小写", example = "jpeg")
    private String format;

    /**
     * 原图文件大小，单位字节，与上传接口的 20MB 上限保持一致。
     */
    @NotNull
    @Min(1)
    @Max(20_971_520)
    @Schema(description = "原图大小，单位字节，最大 20MB", example = "245760")
    private Long fileSize;

    /**
     * 数据万象返回的图片主色调，格式为 0xRRGGBB，用于空间内按主色调筛选。
     */
    @Size(min = 8, max = 8)
    @Pattern(regexp = "^0x[0-9a-fA-F]{6}$")
    @Schema(description = "数据万象识别的图片主色调，格式 0xRRGGBB", example = "0xa18454", nullable = true)
    private String ave;

    /**
     * 上传文件原始名称，创建图片时须原样回传以校验签名；管理员更新图片时省略则使用对象文件名。
     */
    @Size(max = 255)
    @Schema(description = "上传文件原始名称，创建时须原样回传；管理员更新时可省略", nullable = true)
    private String originalFilename;

    /**
     * 规整图片格式，统一转为小写，避免回传值大小写不一致。
     *
     * @param format 前端回传的图片格式
     */
    public void setFormat(String format) {
        this.format = format == null ? null : format.strip().toLowerCase(Locale.ROOT);
    }

    /**
     * 规整原始文件名，空白值按未提供处理。
     *
     * @param originalFilename 前端回传的原始文件名
     */
    public void setOriginalFilename(String originalFilename) {
        this.originalFilename = originalFilename == null || originalFilename.isBlank()
                ? null : originalFilename.strip();
    }

    /**
     * 规整主色调，统一转小写并去掉首尾空白，便于签名比对。
     *
     * @param ave 数据万象返回的主色调
     */
    public void setAve(String ave) {
        this.ave = ave == null || ave.isBlank() ? null : ave.strip().toLowerCase(Locale.ROOT);
    }
}
