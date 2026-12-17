package com.blank.imagecloud.models.vo.coupon;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 活动展示库存包含尚在排队的预占，仅在预占成功后占用个人名额。 */
@Getter
@Setter
@Schema(description = "当前用户的抢券活动详情")
public class CouponClaimVo {

    @Schema(description = "优惠券模板 ID", type = "string", example = "1001")
    private Long id;

    @Schema(description = "优惠券名称")
    private String name;

    @Schema(description = "发行总量，-1 表示不限量")
    private Integer totalCount;

    @Schema(description = "扣除已发和预占后的可领数量，-1 表示不限量")
    private Integer remainingCount;

    @Schema(description = "每人限领数量，-1 表示不限制")
    private Integer perUserLimit;

    @Schema(description = "本人已领取及预占的数量")
    private Integer claimedCount;

    @Schema(description = "开始领取时间，空表示生效即可领", type = "string", format = "local-date-time")
    private LocalDateTime claimStartTime;

    @Schema(description = "实际领取截止时间，含该秒，空表示不限", type = "string", format = "local-date-time")
    private LocalDateTime claimEndTime;

    @Schema(description = "优惠券模板状态", allowableValues = {"ACTIVE", "DISABLED"})
    private String status;
}
