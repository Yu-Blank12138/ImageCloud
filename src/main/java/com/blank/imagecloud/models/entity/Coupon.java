package com.blank.imagecloud.models.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 优惠券模板实体，只保存券批次的发放规则。
 * 领取与核销明细由券实例表承担，本表只冗余累计计数。
 * 优惠形式、适用业务、状态等枚举闭集与字段互斥规则由服务层校验，数据库只保留数值与日期不变量。
 */
@Getter
@Setter
@TableName("coupon")
public class Coupon {

    /** 优惠券模板主键，由应用侧雪花算法生成。 */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 券码或批次编码，管理端展示与检索用，创建后不可修改。 */
    @TableField("code")
    private String code;

    /** 优惠券名称，展示给用户，最多 32 个字符。 */
    @TableField("name")
    private String name;

    /** 使用说明，最多 128 个字符。 */
    @TableField("description")
    private String description;

    /** 优惠形式，AMOUNT 满减券，DISCOUNT 折扣券。 */
    @TableField("coupon_type")
    private String couponType;

    /** 减免金额，单位分，仅满减券使用，折扣券为空。 */
    @TableField("discount_amount_cents")
    private Integer discountAmountCents;

    /** 折扣百分比，80 表示 8 折，仅折扣券使用，满减券为空。 */
    @TableField("discount_percent")
    private Integer discountPercent;

    /** 折扣封顶减免金额，单位分，为空表示不封顶，仅折扣券使用。 */
    @TableField("max_discount_cents")
    private Integer maxDiscountCents;

    /** 使用门槛金额，单位分，0 表示无门槛。 */
    @TableField("min_order_cents")
    private Integer minOrderCents;

    /** 适用业务，ALL 通用，CAPACITY_PACK 空间扩容，VIP 会员。 */
    @TableField("apply_scope")
    private String applyScope;

    /** 发行总量，-1 表示不限量。 */
    @TableField("total_count")
    private Integer totalCount;

    /** 已领取数量，只由领取语句原子累加，应用不得整体回写该字段。 */
    @TableField("issued_count")
    private Integer issuedCount;

    /** 已核销数量，只由核销语句原子累加，应用不得整体回写该字段。 */
    @TableField("used_count")
    private Integer usedCount;

    /** 每人限领数量，-1 表示不限制。 */
    @TableField("per_user_limit")
    private Integer perUserLimit;

    /** 允许抢券的起始时间，空表示模板生效后即可领取。 */
    @TableField("claim_start_time")
    private LocalDateTime claimStartTime;

    /** 允许抢券的截止时间，含该秒，空表示不另设截止时间。 */
    @TableField("claim_end_time")
    private LocalDateTime claimEndTime;

    /** 有效期类型，FIXED 固定区间，RELATIVE 领取后 N 天。 */
    @TableField("valid_type")
    private String validType;

    /** 固定有效期开始日期，含当天，仅 FIXED 使用。 */
    @TableField("valid_from")
    private LocalDate validFrom;

    /** 固定有效期结束日期，含当天，仅 FIXED 使用。 */
    @TableField("valid_to")
    private LocalDate validTo;

    /** 领取后有效天数，含领取当天，仅 RELATIVE 使用。 */
    @TableField("valid_days")
    private Integer validDays;

    /** 模板状态，DRAFT 草稿，ACTIVE 生效，DISABLED 已停用。 */
    @TableField("status")
    private String status;

    /** 创建该模板的管理员用户 ID。 */
    @TableField("created_by")
    private Long createdBy;

    /** 逻辑删除标记，0 未删除，1 已删除。 */
    @TableLogic
    @TableField("is_delete")
    private Integer isDelete;

    /** 创建时间，由数据库在插入时生成，创建后保持不变。 */
    @TableField(value = "created_at", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;

    /** 最近一次编辑时间，初始为创建时间，管理员编辑时由 SQL 写入数据库当前时间。 */
    @TableField("edit_time")
    private LocalDateTime editTime;

    /** MySQL 自动维护的最近变更时间，应用不赋值。 */
    @TableField(value = "update_time", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime updateTime;
}
