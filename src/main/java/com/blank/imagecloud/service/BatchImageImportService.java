package com.blank.imagecloud.service;

import com.blank.imagecloud.models.dto.image.AdminImageImportRequest;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 管理员批量导入外部图片的业务操作，通过 SSE 持续推送抓取与入库进度。
 */
public interface BatchImageImportService {

    /**
     * 启动一次 Unsplash 批量导入任务，立即返回 SSE 连接用于推送进度。
     * 同一管理员同一时间只允许一个导入任务。
     *
     * @param operatorId 已通过管理员鉴权的当前用户 ID
     * @param request 搜索关键词与本次导入数量
     * @return 推送 progress、done 事件的 SSE 连接
     */
    SseEmitter importFromUnsplash(Long operatorId, AdminImageImportRequest request);
}
