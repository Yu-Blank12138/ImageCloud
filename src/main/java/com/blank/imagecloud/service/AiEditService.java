package com.blank.imagecloud.service;

import com.blank.imagecloud.models.dto.other.AiEditRequest;
import com.blank.imagecloud.models.vo.ai.AiEditQuotaVo;
import com.blank.imagecloud.models.vo.ai.AiEditTaskVo;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 定义 AI 改图的任务提交、状态查询、取消与额度查询操作。
 * 所有图片仅写入 ai-tmp 临时目录，不进入图库、不扣空间容量。
 */
public interface AiEditService {

    /**
     * 提交一次 AI 改图任务，扣减点数后异步执行。
     *
     * @param userId 当前登录用户 ID
     * @param request 功能、原图、涂抹图与参数
     * @return 新建任务的状态
     */
    AiEditTaskVo submit(Long userId, AiEditRequest request);

    /**
     * 查询本人发起的任务状态与结果。
     *
     * @param userId 当前登录用户 ID
     * @param taskId 任务 ID
     * @return 任务状态
     */
    AiEditTaskVo getTask(Long userId, Long taskId);

    /**
     * 订阅任务进度，状态变化时通过 SSE 推送，任务结束时自动关闭连接。
     *
     * @param userId 当前登录用户 ID
     * @param taskId 任务 ID
     * @return SSE 连接
     */
    SseEmitter streamTask(Long userId, Long taskId);

    /**
     * 取消进行中的任务，失败与取消的任务不计入月度点数。
     *
     * @param userId 当前登录用户 ID
     * @param taskId 任务 ID
     */
    void cancel(Long userId, Long taskId);

    /**
     * 查询当月额度、已用点数与各功能可生成次数。
     *
     * @param userId 当前登录用户 ID
     * @return 额度信息
     */
    AiEditQuotaVo getQuota(Long userId);
}
