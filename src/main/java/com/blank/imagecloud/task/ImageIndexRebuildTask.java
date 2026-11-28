package com.blank.imagecloud.task;

import com.blank.imagecloud.service.ImageSearchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 图片检索索引的全量重建任务。
 *
 * <p>每日重建一次，修复消息丢失或消费失败造成的长期索引漂移。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "imagecloud.search", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ImageIndexRebuildTask {

    private final ImageSearchService imageSearchService;

    /**
     * 按配置的 cron 重建索引。
     */
    @Scheduled(cron = "${imagecloud.search.rebuild-cron:0 30 3 * * ?}")
    public void rebuildImageIndex() {
        try {
            imageSearchService.rebuildIndex();
        } catch (Exception e) {
            log.error("Failed to rebuild image search index", e);
        }
    }
}
