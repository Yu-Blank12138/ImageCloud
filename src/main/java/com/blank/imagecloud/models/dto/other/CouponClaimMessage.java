package com.blank.imagecloud.models.dto.other;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** 抢券消息只携带服务端确认的身份、幂等标识和预占时间。 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class CouponClaimMessage {
    private Long claimId;
    private String requestId;
    private Long couponId;
    private Long userId;
    private LocalDateTime claimedAt;
}
