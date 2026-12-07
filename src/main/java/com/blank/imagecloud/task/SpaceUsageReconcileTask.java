package com.blank.imagecloud.task;

import com.blank.imagecloud.service.SpaceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 空间已用容量每日对账任务。
 *
 * <p>按图片表重新计算各空间已用容量与图片张数，修复并发写入异常或异常退出造成的漂移。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SpaceUsageReconcileTask {

    private final SpaceService spaceService;

    /**
     * 按配置的 cron 重算空间用量。
     */
    @Scheduled(cron = "${imagecloud.space.reconcile-cron:0 0 4 * * ?}")
    public void reconcileSpaceUsage() {
        try {
            spaceService.recomputeAllUsage();
        } catch (Exception e) {
            log.error("Failed to reconcile space usage", e);
        }
    }
}
