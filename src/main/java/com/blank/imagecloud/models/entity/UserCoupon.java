package com.blank.imagecloud.models.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** 发放给用户的优惠券实例，保存领取时确定的有效期。 */
@Getter
@Setter
@TableName("user_coupon")
public class UserCoupon {

    /** 发券事务生成的用户券雪花 ID。 */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 所属优惠券模板 ID。 */
    @TableField("coupon_id")
    private Long couponId;

    /** 领取用户 ID。 */
    @TableField("user_id")
    private Long userId;

    /** 唯一对应的领取记录 ID。 */
    @TableField("claim_id")
    private Long claimId;

    /** 用户在当前模板下的领取序号，从 1 开始。 */
    @TableField("claim_no")
    private Integer claimNo;

    /** 使用状态，默认 UNUSED 未使用，USED 已核销，EXPIRED 已过期。 */
    @TableField("status")
    private String status;

    /** 实际生效日期，含当天。 */
    @TableField("valid_from")
    private LocalDate validFrom;

    /** 实际到期日期，含当天。 */
    @TableField("valid_to")
    private LocalDate validTo;

    /** 原始领取时间，不受排队延迟影响。 */
    @TableField("claimed_at")
    private LocalDateTime claimedAt;

    /** 实际核销时间，未核销时为空。 */
    @TableField("used_at")
    private LocalDateTime usedAt;

    /** 创建时间，由 MySQL 生成。 */
    @TableField(value = "created_at", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;

    /** 变更时间，由 MySQL 自动维护。 */
    @TableField(value = "update_time", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime updateTime;
}
