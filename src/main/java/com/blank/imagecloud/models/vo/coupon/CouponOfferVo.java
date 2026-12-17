package com.blank.imagecloud.models.vo.coupon;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 领券中心展示的优惠券模板，附带缓存库存与当前用户在本文档下的已领取数量。
 * 剩余数量由 Redis 库存快照提供，包含尚在排队的预占。
 */
@Getter
@Setter
@Schema(description = "领券中心的优惠券模板")
public class CouponOfferVo {

    @Schema(description = "优惠券模板 ID", type = "string", example = "7")
    private Long id;

    @Schema(description = "优惠券名称", example = "空间扩容满 100 减 20")
    private String name;

    @Schema(description = "使用说明", nullable = true)
    private String description;

    @Schema(description = "优惠形式，AMOUNT 满减券，DISCOUNT 折扣券", allowableValues = {"AMOUNT", "DISCOUNT"})
    private String couponType;

    @Schema(description = "减免金额，单位分，仅满减券有值", example = "2000", nullable = true)
    private Integer discountAmountCents;

    @Schema(description = "折扣百分比，80 表示 8 折，仅折扣券有值", example = "80", nullable = true)
    private Integer discountPercent;

    @Schema(description = "折扣封顶减免金额，单位分，仅折扣券可能为空以外的值", example = "5000", nullable = true)
    private Integer maxDiscountCents;

    @Schema(description = "使用门槛金额，单位分，0 表示无门槛", example = "10000")
    private Integer minOrderCents;

    @Schema(description = "适用业务，ALL 通用，CAPACITY_PACK 空间扩容，VIP 会员",
            allowableValues = {"ALL", "CAPACITY_PACK", "VIP"})
    private String applyScope;

    @Schema(description = "有效期类型，FIXED 固定区间，RELATIVE 领取后 N 天",
            allowableValues = {"FIXED", "RELATIVE"})
    private String validType;

    @Schema(description = "有效期开始日期，含当天，仅 FIXED 有值", type = "string", format = "date", nullable = true)
    private LocalDate validFrom;

    @Schema(description = "有效期结束日期，含当天，仅 FIXED 有值", type = "string", format = "date", nullable = true)
    private LocalDate validTo;

    @Schema(description = "领取后有效天数，含领取当天，仅 RELATIVE 有值", example = "30", nullable = true)
    private Integer validDays;

    @Schema(description = "发行总量，-1 表示不限量", example = "1000")
    private Integer totalCount;

    @Schema(description = "扣除已发和预占后的可领数量，-1 表示不限量", example = "872")
    private Integer remainingCount;

    @Schema(description = "每人限领数量，-1 表示不限制", example = "1")
    private Integer perUserLimit;

    @Schema(description = "本人已领取的数量，不包含排队中的预占", example = "1")
    private Integer myClaimedCount;

    @Schema(description = "抢券开始时间，空表示生效即可领取", type = "string", format = "local-date-time", nullable = true)
    private LocalDateTime claimStartTime;

    @Schema(description = "抢券截止时间，含该秒，空表示不另设截止时间",
            type = "string", format = "local-date-time", nullable = true)
    private LocalDateTime claimEndTime;

    @Schema(description = "模板状态，ACTIVE 生效", allowableValues = {"ACTIVE"})
    private String status;
}
