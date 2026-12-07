package com.blank.imagecloud.constant;

/** 扩展包记录状态，存储在 space_capacity_pack.status。 */
public enum SpaceCapacityPackStatus {
    /** 已下单待支付，不累加容量。 */
    PENDING,
    /** 支付完成或管理员发放，容量已累加。 */
    COMPLETED,
    /** 已取消，不累加容量。 */
    CANCELLED
}
