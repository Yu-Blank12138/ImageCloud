package com.blank.imagecloud.models.dto.space;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/** 购买空间容量扩展包的请求，当前为模拟支付，下单即到账。 */
@Getter
@Setter
@Schema(description = "购买空间容量扩展包请求")
public class SpacePackPurchaseRequest {

    /** 目标空间 ID。 */
    @NotNull
    @Positive
    @Schema(description = "目标空间 ID", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long spaceId;

    /** 套餐编码。 */
    @NotBlank
    @Size(max = 32)
    @Schema(description = "套餐编码，取套餐目录接口返回的 code", example = "PACK_50G")
    private String packCode;
}
