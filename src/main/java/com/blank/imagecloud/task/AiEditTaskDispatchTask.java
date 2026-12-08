package com.blank.imagecloud.task;

import com.blank.imagecloud.service.AiEditService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * AI 改图任务调度任务。
 *
 * <p>任务提交由 RabbitMQ 消息驱动，这里只负责两件事：高频轮询进行中的任务，
 * 以及低频兜底扫描长期排队的任务。两者都只推进一批就返回，不在调度线程内等待。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AiEditTaskDispatchTask {

    private final AiEditService aiEditService;

    /**
     * 周期性轮询进行中的任务，每次只查询一次厂商。
     */
    @Scheduled(fixedDelayString = "${imagecloud.ai.poll-interval:2s}")
    public void pollRunningTasks() {
        try {
            aiEditService.pollRunningTasks();
        } catch (Exception e) {
            log.error("Failed to poll AI edit tasks", e);
        }
    }

    /**
     * 低频扫描长期未被消费的排队任务，兜底消息丢失或投递失败。
     */
    @Scheduled(fixedDelayString = "${imagecloud.ai.pending-sweep-interval:60s}")
    public void sweepPendingTasks() {
        try {
            aiEditService.sweepPendingTasks();
        } catch (Exception e) {
            log.error("Failed to sweep pending AI edit tasks", e);
        }
    }
}
