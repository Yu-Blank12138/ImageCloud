package com.blank.imagecloud.listener;

import com.blank.imagecloud.config.AiTaskQueueConfig;
import com.blank.imagecloud.service.AiEditService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * AI 改图任务分发消息消费者。
 *
 * <p>消息只携带任务 ID，消费端抢占任务后提交厂商；重复投递由任务状态抢占保证幂等。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "imagecloud.ai", name = "mq-enabled", havingValue = "true", matchIfMissing = true)
public class AiTaskListener {

    private final AiEditService aiEditService;

    /**
     * 处理任务分发消息。
     *
     * @param taskId 待提交厂商的任务 ID
     */
    @RabbitListener(queues = AiTaskQueueConfig.AI_TASK_DISPATCH_QUEUE)
    public void onAiTaskMessage(Long taskId) {
        aiEditService.dispatchTask(taskId);
    }
}
