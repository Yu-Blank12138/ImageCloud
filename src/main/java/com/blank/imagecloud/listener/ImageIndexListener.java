package com.blank.imagecloud.listener;

import com.blank.imagecloud.config.RabbitMqConfig;
import com.blank.imagecloud.service.ImageSearchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 图片索引同步消息消费者。
 *
 * <p>消息只携带图片 ID，消费端回查数据库决定写入还是删除文档；消费失败会进入停放队列。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "imagecloud.search", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ImageIndexListener {

    private final ImageSearchService imageSearchService;

    /**
     * 处理图片索引同步消息。
     *
     * @param imageId 发生变更的图片 ID
     */
    @RabbitListener(queues = RabbitMqConfig.IMAGE_SYNC_QUEUE)
    public void onImageIndexMessage(Long imageId) {
        imageSearchService.syncDocument(imageId);
    }
}
