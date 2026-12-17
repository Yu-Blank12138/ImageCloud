package com.blank.imagecloud.models.vo.coupon;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** 管理员视角的优惠券模板详情，包含发放规则、有效期、计数与审计信息。 */
@Getter
@Setter
@Schema(description = "优惠券模板详情")
public class CouponVo {

    @Schema(description = "优惠券模板 ID", example = "7")
    Long id;

    @Schema(description = "券码或批次编码，创建后不可修改", example = "CAPACITY_2026Q1")
    String code;

    @Schema(description = "优惠券名称", example = "空间扩容满 100 减 20")
    String name;

    @Schema(description = "使用说明", nullable = true)
    String description;

    @Schema(description = "优惠形式，AMOUNT 满减券，DISCOUNT 折扣券", allowableValues = {"AMOUNT", "DISCOUNT"})
    String couponType;

    @Schema(description = "减免金额，单位分，仅满减券有值", example = "2000", nullable = true)
    Integer discountAmountCents;

    @Schema(description = "折扣百分比，80 表示 8 折，仅折扣券有值", example = "80", nullable = true)
    Integer discountPercent;

    @Schema(description = "折扣封顶减免金额，单位分，仅折扣券可能为空以外的值", example = "5000", nullable = true)
    Integer maxDiscountCents;

    @Schema(description = "使用门槛金额，单位分，0 表示无门槛", example = "10000")
    Integer minOrderCents;

    @Schema(description = "适用业务，ALL 通用，CAPACITY_PACK 空间扩容，VIP 会员",
            allowableValues = {"ALL", "CAPACITY_PACK", "VIP"})
    String applyScope;

    @Schema(description = "发行总量，-1 表示不限量", example = "1000")
    Integer totalCount;

    @Schema(description = "已领取数量", example = "128")
    Integer issuedCount;

    @Schema(description = "已核销数量", example = "96")
    Integer usedCount;

    @Schema(description = "每人限领数量，-1 表示不限制", example = "1")
    Integer perUserLimit;

    @Schema(description = "抢券开始时间，空表示生效即可领取", type = "string", format = "local-date-time")
    LocalDateTime claimStartTime;

    @Schema(description = "抢券截止时间，含该秒，空表示不另设截止时间", type = "string", format = "local-date-time")
    LocalDateTime claimEndTime;

    @Schema(description = "有效期类型，FIXED 固定区间，RELATIVE 领取后 N 天",
            allowableValues = {"FIXED", "RELATIVE"})
    String validType;

    @Schema(description = "有效期开始日期，含当天，仅 FIXED 有值", type = "string", format = "date", nullable = true)
    LocalDate validFrom;

    @Schema(description = "有效期结束日期，含当天，仅 FIXED 有值", type = "string", format = "date", nullable = true)
    LocalDate validTo;

    @Schema(description = "领取后有效天数，含领取当天，仅 RELATIVE 有值", example = "30", nullable = true)
    Integer validDays;

    @Schema(description = "模板状态，DRAFT 草稿，ACTIVE 生效，DISABLED 已停用",
            allowableValues = {"DRAFT", "ACTIVE", "DISABLED"})
    String status;

    @Schema(description = "创建该模板的管理员用户 ID", example = "1")
    Long createdBy;

    @Schema(description = "创建时间", type = "string", format = "local-date-time", nullable = true)
    LocalDateTime createdAt;

    @Schema(description = "最近一次编辑时间", type = "string", format = "local-date-time", nullable = true)
    LocalDateTime editTime;
}
