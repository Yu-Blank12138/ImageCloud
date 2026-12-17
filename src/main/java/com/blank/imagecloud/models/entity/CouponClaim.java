package com.blank.imagecloud.models.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 优惠券领取记录，重投时以数据库中的终态为准。 */
@Getter
@Setter
@TableName("coupon_claim")
public class CouponClaim {

    /** 确认中与排队中由 Redis 维护，数据库事务只提交成功或失败的终态。 */
    public enum Status {
        CONFIRMING, PENDING, SUCCESS, FAILED
    }

    /** 预占时生成的领取记录雪花 ID。 */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 客户端幂等标识，仅在当前用户与模板内唯一。 */
    @TableField("request_id")
    private String requestId;

    /** 优惠券模板 ID。 */
    @TableField("coupon_id")
    private Long couponId;

    /** 从登录态取得的用户 ID。 */
    @TableField("user_id")
    private Long userId;

    /** 发券结果，SUCCESS 成功，FAILED 失败。 */
    @TableField("status")
    private Status status;

    /** 成功后关联的用户券 ID。 */
    @TableField("user_coupon_id")
    private Long userCouponId;

    /** 确定失败的业务原因，成功时为空。 */
    @TableField("fail_reason")
    private String failReason;

    /** 预占发生时间，消费重试时保持不变。 */
    @TableField("requested_at")
    private LocalDateTime requestedAt;

    /** 创建时间，由 MySQL 生成。 */
    @TableField(value = "created_at", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;

    /** 变更时间，由 MySQL 自动维护。 */
    @TableField(value = "update_time", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime updateTime;
}
