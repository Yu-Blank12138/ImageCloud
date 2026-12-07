package com.blank.imagecloud.models.dto.image;

import com.blank.imagecloud.constant.ImageConstant;
import com.blank.imagecloud.models.dto.PageRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.Setter;

/** 空间内图片的分页查询请求，目标空间由请求体指定，可选按主色调筛选。 */
@Getter
@Setter
@Schema(description = "空间内图片分页查询条件")
public class SpaceImageQueryRequest extends PageRequest {

    /** 目标空间 ID。 */
    @NotNull
    @Positive
    @Schema(description = "目标空间 ID", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long spaceId;

    /** 可选的颜色筛选值，格式为 #RRGGBB，省略时按上传时间倒序返回。 */
    @Pattern(regexp = "^#[0-9a-fA-F]{6}$", message = "颜色格式应为 #RRGGBB")
    @Schema(description = "可选颜色筛选值，格式 #RRGGBB", example = "#2f6fd0", nullable = true)
    private String color;

    /** 颜色相似度容差，0–100，越大匹配范围越宽，仅在提交 color 时生效。 */
    @Min(0)
    @Max(100)
    @Schema(description = "颜色相似度容差，0–100，默认 30", defaultValue = "30", minimum = "0", maximum = "100")
    private Integer tolerance = ImageConstant.COLOR_TOLERANCE_DEFAULT;

    /**
     * 设置容差，空值沿用默认容差。
     *
     * @param tolerance 0–100 的相似度容差
     */
    public void setTolerance(Integer tolerance) {
        this.tolerance = tolerance == null ? ImageConstant.COLOR_TOLERANCE_DEFAULT : tolerance;
    }
}
