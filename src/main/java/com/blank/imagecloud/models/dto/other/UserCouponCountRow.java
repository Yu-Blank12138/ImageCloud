package com.blank.imagecloud.models.dto.other;

import lombok.Getter;
import lombok.Setter;

/** 用户券按模板分组的数量行，仅用于内部组装领券中心的本人已领取数量。 */
@Getter
@Setter
public class UserCouponCountRow {

    /** 优惠券模板 ID。 */
    private Long couponId;

    /** 当前用户在该模板下已发放的券数。 */
    private Integer claimedCount;
}
