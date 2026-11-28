package com.blank.imagecloud.task;

import com.blank.imagecloud.service.ImageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 图片浏览量增量刷库任务，周期性把 Redis 中暂存的浏览量增量刷入 image 表。
 * 任务本身只做触发，消费逻辑、预算控制与分布式锁全部由图片服务实现。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ViewCountFlushTask {

    private final ImageService imageService;

    /**
     * 定时触发浏览量增量刷库，任务内部处理异常，此处不额外捕获。
     */
    @Scheduled(fixedDelayString = "${imagecloud.view-count.flush-interval-ms:60000}")
    public void flushViewCount() {
        imageService.flushViewCountDeltas();
    }
}
