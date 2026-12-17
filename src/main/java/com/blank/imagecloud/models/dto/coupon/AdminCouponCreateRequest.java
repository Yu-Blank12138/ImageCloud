package com.blank.imagecloud.models.dto.coupon;

import com.blank.imagecloud.constant.CouponConstant;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 管理员发布优惠券的请求，通过 JSON 请求体提交。
 * 优惠形式与有效期模式的字段互斥关系在服务层按目标状态校验。
 */
@Getter
@Setter
@Schema(description = "管理员发布优惠券请求")
public class AdminCouponCreateRequest {

    /** 券码或批次编码，创建后不可修改。 */
    @NotBlank
    @Size(max = CouponConstant.CODE_MAX_LENGTH)
    @Pattern(regexp = "^[A-Za-z0-9_-]+$", message = "券码只能包含字母、数字、下划线与短横线")
    @Schema(description = "券码或批次编码，仅字母、数字、下划线与短横线，最多 32 个字符，创建后不可修改",
            example = "CAPACITY_2026Q1", requiredMode = Schema.RequiredMode.REQUIRED)
    private String code;

    /** 优惠券名称。 */
    @NotBlank
    @Size(max = CouponConstant.NAME_MAX_LENGTH)
    @Schema(description = "优惠券名称，最多 32 个字符", example = "空间扩容满 100 减 20",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private String name;

    /** 使用说明，可省略。 */
    @Size(max = CouponConstant.DESCRIPTION_MAX_LENGTH)
    @Schema(description = "使用说明，最多 128 个字符", nullable = true)
    private String description;

    /** 优惠形式，AMOUNT 满减券，DISCOUNT 折扣券。 */
    @NotBlank
    @Schema(description = "优惠形式，AMOUNT 满减券，DISCOUNT 折扣券", allowableValues = {"AMOUNT", "DISCOUNT"},
            requiredMode = Schema.RequiredMode.REQUIRED)
    private String couponType;

    /** 减免金额，单位分，仅满减券使用。 */
    @Positive
    @Schema(description = "减免金额，单位分，仅满减券使用", example = "2000", nullable = true)
    private Integer discountAmountCents;

    /** 折扣百分比，80 表示 8 折，仅折扣券使用。 */
    @Min(CouponConstant.DISCOUNT_PERCENT_MIN)
    @Max(CouponConstant.DISCOUNT_PERCENT_MAX)
    @Schema(description = "折扣百分比，80 表示 8 折，仅折扣券使用，范围 1–99", example = "80", nullable = true)
    private Integer discountPercent;

    /** 折扣封顶减免金额，单位分，仅折扣券使用。 */
    @Positive
    @Schema(description = "折扣封顶减免金额，单位分，为空表示不封顶，仅折扣券使用", example = "5000", nullable = true)
    private Integer maxDiscountCents;

    /** 使用门槛金额，单位分，0 表示无门槛。 */
    @NotNull
    @Min(0)
    @Schema(description = "使用门槛金额，单位分，0 表示无门槛", example = "10000",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private Integer minOrderCents;

    /** 适用业务，ALL 通用，CAPACITY_PACK 空间扩容，VIP 会员。 */
    @NotBlank
    @Schema(description = "适用业务，ALL 通用，CAPACITY_PACK 空间扩容，VIP 会员",
            allowableValues = {"ALL", "CAPACITY_PACK", "VIP"}, requiredMode = Schema.RequiredMode.REQUIRED)
    private String applyScope;

    /** 发行总量，-1 表示不限量。 */
    @NotNull
    @Min(-1)
    @Schema(description = "发行总量，-1 表示不限量", example = "1000", requiredMode = Schema.RequiredMode.REQUIRED)
    private Integer totalCount;

    /** 每人限领数量，-1 表示不限制。 */
    @NotNull
    @Min(-1)
    @Schema(description = "每人限领数量，-1 表示不限制，必须大于 0 或等于 -1", example = "1",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private Integer perUserLimit;

    @Schema(description = "抢券开始时间，含该秒，省略时生效即可领取", type = "string", format = "local-date-time")
    private LocalDateTime claimStartTime;

    @Schema(description = "抢券截止时间，含该秒，省略时不另设截止时间", type = "string", format = "local-date-time")
    private LocalDateTime claimEndTime;

    /** 有效期类型，FIXED 固定区间，RELATIVE 领取后 N 天。 */
    @NotBlank
    @Schema(description = "有效期类型，FIXED 固定区间，RELATIVE 领取后 N 天",
            allowableValues = {"FIXED", "RELATIVE"}, requiredMode = Schema.RequiredMode.REQUIRED)
    private String validType;

    /** 固定有效期开始日期，仅 FIXED 使用。 */
    @Schema(description = "有效期开始日期，含当天，仅 FIXED 使用", type = "string", format = "date",
            example = "2026-01-01", nullable = true)
    private LocalDate validFrom;

    /** 固定有效期结束日期，仅 FIXED 使用。 */
    @Schema(description = "有效期结束日期，含当天，仅 FIXED 使用", type = "string", format = "date",
            example = "2026-03-31", nullable = true)
    private LocalDate validTo;

    /** 领取后有效天数，含领取当天，仅 RELATIVE 使用。 */
    @Min(1)
    @Schema(description = "领取后有效天数，含领取当天，仅 RELATIVE 使用", example = "30", nullable = true)
    private Integer validDays;

    /** 模板状态，省略时按草稿发布。 */
    @Schema(description = "模板状态，省略时创建为草稿", allowableValues = {"DRAFT", "ACTIVE", "DISABLED"},
            nullable = true)
    private String status;
}
