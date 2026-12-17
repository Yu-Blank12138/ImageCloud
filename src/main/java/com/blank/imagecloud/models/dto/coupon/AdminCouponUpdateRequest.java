package com.blank.imagecloud.models.dto.coupon;

import com.blank.imagecloud.constant.CouponConstant;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 管理员局部修改优惠券的请求，通过 JSON 请求体提交。
 * 省略或为 null 的字段保持原值；券码创建后不可修改，因此不在本请求中。
 * 切换优惠形式或有效期类型时，另一模式的专属字段由服务端自动清空。
 */
@Getter
@Setter
@Schema(description = "管理员修改优惠券请求，省略或为 null 的字段保持原值")
public class AdminCouponUpdateRequest {

    /** 目标优惠券模板 ID，修改类请求的 ID 统一放在请求体中。 */
    @NotNull
    @Positive
    @Schema(description = "目标优惠券模板 ID", example = "7", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long id;

    /** 新的优惠券名称，省略时保持原值。 */
    @Size(max = CouponConstant.NAME_MAX_LENGTH)
    @Schema(description = "新的优惠券名称，省略时保持原值，最多 32 个字符", nullable = true)
    private String name;

    /** 新的使用说明，省略时保持原值，传空字符串表示清空。 */
    @Size(max = CouponConstant.DESCRIPTION_MAX_LENGTH)
    @Schema(description = "新的使用说明，省略时保持原值，传空字符串表示清空，最多 128 个字符", nullable = true)
    private String description;

    /** 新的优惠形式，省略时保持原值。 */
    @Schema(description = "新的优惠形式，省略时保持原值，AMOUNT 满减券，DISCOUNT 折扣券",
            allowableValues = {"AMOUNT", "DISCOUNT"}, nullable = true)
    private String couponType;

    /** 新的减免金额，单位分，省略时保持原值，仅满减券使用。 */
    @Positive
    @Schema(description = "新的减免金额，单位分，省略时保持原值，仅满减券使用", nullable = true)
    private Integer discountAmountCents;

    /** 新的折扣百分比，省略时保持原值，仅折扣券使用。 */
    @Min(CouponConstant.DISCOUNT_PERCENT_MIN)
    @Max(CouponConstant.DISCOUNT_PERCENT_MAX)
    @Schema(description = "新的折扣百分比，80 表示 8 折，省略时保持原值，仅折扣券使用，范围 1–99", nullable = true)
    private Integer discountPercent;

    /** 新的折扣封顶减免金额，单位分，省略时保持原值，仅折扣券使用。 */
    @Positive
    @Schema(description = "新的折扣封顶减免金额，单位分，省略时保持原值，仅折扣券使用", nullable = true)
    private Integer maxDiscountCents;

    /** 新的使用门槛金额，单位分，省略时保持原值。 */
    @Min(0)
    @Schema(description = "新的使用门槛金额，单位分，0 表示无门槛，省略时保持原值", nullable = true)
    private Integer minOrderCents;

    /** 新的适用业务，省略时保持原值。 */
    @Schema(description = "新的适用业务，省略时保持原值，" + "ALL 通用，CAPACITY_PACK 空间扩容，VIP 会员",
            allowableValues = {"ALL", "CAPACITY_PACK", "VIP"}, nullable = true)
    private String applyScope;

    /** 新的发行总量，-1 表示不限量，省略时保持原值。 */
    @Min(-1)
    @Schema(description = "新的发行总量，-1 表示不限量，省略时保持原值，不得小于已领取数量", nullable = true)
    private Integer totalCount;

    /** 新的每人限领数量，-1 表示不限制，省略时保持原值。 */
    @Min(-1)
    @Schema(description = "新的每人限领数量，-1 表示不限制，省略时保持原值", nullable = true)
    private Integer perUserLimit;

    @Schema(description = "抢券开始时间，含该秒，省略时保持原值", type = "string", format = "local-date-time")
    private LocalDateTime claimStartTime;

    @Schema(description = "抢券截止时间，含该秒，省略时保持原值", type = "string", format = "local-date-time")
    private LocalDateTime claimEndTime;

    /** 新的有效期类型，省略时保持原值。 */
    @Schema(description = "新的有效期类型，省略时保持原值，FIXED 固定区间，RELATIVE 领取后 N 天",
            allowableValues = {"FIXED", "RELATIVE"}, nullable = true)
    private String validType;

    /** 新的固定有效期开始日期，省略时保持原值。 */
    @Schema(description = "新的有效期开始日期，含当天，省略时保持原值，仅 FIXED 使用",
            type = "string", format = "date", nullable = true)
    private LocalDate validFrom;

    /** 新的固定有效期结束日期，省略时保持原值。 */
    @Schema(description = "新的有效期结束日期，含当天，省略时保持原值，仅 FIXED 使用",
            type = "string", format = "date", nullable = true)
    private LocalDate validTo;

    /** 新的领取后有效天数，省略时保持原值。 */
    @Min(1)
    @Schema(description = "新的领取后有效天数，含领取当天，省略时保持原值，仅 RELATIVE 使用", nullable = true)
    private Integer validDays;

    /** 新的模板状态，省略时保持原值。 */
    @Schema(description = "新的模板状态，省略时保持原值", allowableValues = {"DRAFT", "ACTIVE", "DISABLED"},
            nullable = true)
    private String status;
}
