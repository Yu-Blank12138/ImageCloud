package com.blank.imagecloud.models.vo.coupon;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 本人已领取的优惠券实例，优惠规则取自模板快照，模板删除后名称使用兜底文案。
 * 状态由券实例状态与有效到期日合成，未使用但已过期的券展示为 EXPIRED。
 */
@Getter
@Setter
@Schema(description = "我的优惠券")
public class MyCouponVo {

    @Schema(description = "用户券 ID", type = "string", example = "2034567890123456789")
    private Long id;

    @Schema(description = "优惠券模板 ID", type = "string", example = "7")
    private Long couponId;

    @Schema(description = "优惠券名称，模板已删除时为固定兜底文案", example = "空间扩容满 100 减 20")
    private String name;

    @Schema(description = "优惠形式，AMOUNT 满减券，DISCOUNT 折扣券，模板已删除时为空",
            allowableValues = {"AMOUNT", "DISCOUNT"}, nullable = true)
    private String couponType;

    @Schema(description = "减免金额，单位分，仅满减券有值", example = "2000", nullable = true)
    private Integer discountAmountCents;

    @Schema(description = "折扣百分比，80 表示 8 折，仅折扣券有值", example = "80", nullable = true)
    private Integer discountPercent;

    @Schema(description = "折扣封顶减免金额，单位分，为空表示不封顶", example = "5000", nullable = true)
    private Integer maxDiscountCents;

    @Schema(description = "使用门槛金额，单位分，0 表示无门槛", example = "10000", nullable = true)
    private Integer minOrderCents;

    @Schema(description = "适用业务，ALL 通用，CAPACITY_PACK 空间扩容，VIP 会员",
            allowableValues = {"ALL", "CAPACITY_PACK", "VIP"}, nullable = true)
    private String applyScope;

    @Schema(description = "券状态，UNUSED 未使用，USED 已使用，EXPIRED 已过期",
            allowableValues = {"UNUSED", "USED", "EXPIRED"})
    private String status;

    @Schema(description = "生效日期，含当天", type = "string", format = "date")
    private LocalDate validFrom;

    @Schema(description = "失效日期，含当天", type = "string", format = "date")
    private LocalDate validTo;

    @Schema(description = "领取时间", type = "string", format = "local-date-time")
    private LocalDateTime claimedAt;

    @Schema(description = "核销时间，未核销时为空", type = "string", format = "local-date-time", nullable = true)
    private LocalDateTime usedAt;
}
