package com.blank.imagecloud.models.dto.coupon;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import lombok.Setter;

/** 同一次操作重试时，客户端应复用原请求标识。 */
@Getter
@Setter
@Schema(description = "抢券请求")
public class CouponClaimRequest {

    /** 请求标识不含分隔符，提交与查询采用相同的格式校验。 */
    public static final String REQUEST_ID_PATTERN = "[A-Za-z0-9_-]{1,64}";

    @NotBlank
    @Pattern(regexp = REQUEST_ID_PATTERN)
    @Schema(description = "1 至 64 位字母、数字、下划线或短横线，同一次领取重试时保持不变",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "74b297b0-3200-43f0-9ccb-414985c994b2")
    private String requestId;
}
