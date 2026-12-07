package com.blank.imagecloud.models.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 空间容量扩展包记录，记录购买或管理员发放的扩容结果与价格快照。 */
@Getter
@Setter
@TableName("space_capacity_pack")
public class SpaceCapacityPackRecord {

    /** 记录主键，由应用侧雪花算法生成。 */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 空间 ID。 */
    @TableField("space_id")
    private Long spaceId;

    /** 购买或发放操作人用户 ID。 */
    @TableField("buyer_id")
    private Long buyerId;

    /** 套餐编码快照，管理员发放时为 ADMIN_GRANT。 */
    @TableField("pack_code")
    private String packCode;

    /** 本次扩容字节数，必须大于零。 */
    @TableField("capacity_bytes_delta")
    private Long capacityBytesDelta;

    /** 下单时价格快照，单位分，管理员发放为 0。 */
    @TableField("price_cents")
    private Integer priceCents;

    /** 状态，PENDING 待支付，COMPLETED 已完成，CANCELLED 已取消。 */
    @TableField("status")
    private String status;

    /** 创建时间，由数据库生成，应用不赋值。 */
    @TableField(value = "created_at", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;
}
