package com.blank.imagecloud.models.dto.image;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/**
 * 管理员批量导入 Unsplash 图片的请求参数。
 */
@Getter
@Setter
@Schema(description = "管理员批量导入 Unsplash 图片请求")
public class AdminImageImportRequest {

    /**
     * 搜索关键词，作为 Unsplash 搜索页的查询条件。
     */
    @NotBlank(message = "请输入查询关键词")
    @Size(max = 64, message = "查询关键词不能超过 64 个字符")
    @Schema(description = "搜索关键词", example = "nature")
    private String query;

    /**
     * 本次希望导入的图片数量，省略时使用服务端配置的最大值。
     */
    @Min(value = 1, message = "导入数量至少为 1")
    @Max(value = 60, message = "单次最多导入 60 张图片")
    @Schema(description = "导入数量，1-60，省略时使用服务端上限", example = "30", nullable = true)
    private Integer count;
}
