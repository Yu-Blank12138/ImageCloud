package com.blank.imagecloud.models.vo.coupon;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;

/** 提交和查询使用同一结果，数据库提交后才返回成功及用户券 ID。 */
@Value
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "抢券受理状态与发放结果")
public class CouponClaimResultVo {

    @Schema(description = "领取记录 ID", type = "string", example = "2034567890123456789")
    Long claimId;

    @Schema(description = "确认中、排队中、发券成功或确定失败",
            allowableValues = {"CONFIRMING", "PENDING", "SUCCESS", "FAILED"})
    String status;

    @Schema(description = "未完成时建议再次查询的间隔，毫秒", example = "1000")
    Integer retryAfterMs;

    @Schema(description = "发券成功后的用户券 ID", type = "string")
    Long userCouponId;

    @Schema(description = "确定失败时的业务原因")
    String failReason;
}
