package com.blank.imagecloud.task;

import com.blank.imagecloud.service.CouponService;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 抢券预热与超时请求巡检，跨实例通过 Redis 原子领取待处理批次。 */
@Component
@RequiredArgsConstructor
public class CouponClaimCompensationTask {

    private final CouponService couponService;

    /**
     * 启动后预热存量活动，后续周期性修复未确认的投递和未回写的终态。
     */
    @Scheduled(fixedDelay = 10000)
    public void compensate() {
        couponService.compensateClaims();
    }
}
