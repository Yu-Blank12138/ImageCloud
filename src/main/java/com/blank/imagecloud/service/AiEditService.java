package com.blank.imagecloud.service;

import com.blank.imagecloud.models.dto.other.AiEditRequest;
import com.blank.imagecloud.models.vo.ai.AiEditQuotaVo;
import com.blank.imagecloud.models.vo.ai.AiEditTaskVo;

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

    /**
     * 消费任务分发消息：抢占排队任务并提交厂商。
     * 重复投递时任务可能已不在排队状态，直接跳过。
     *
     * @param taskId 任务 ID
     */
    void dispatchTask(Long taskId);

    /**
     * 轮询进行中的任务，每次只查询一次厂商，未完成留到下一轮。
     * 多实例部署时通过 Redis 锁保证同一时刻只有一个实例执行。
     */
    void pollRunningTasks();

    /**
     * 低频扫描长期排队的任务，兜底消息丢失，重新投递或直接提交。
     */
    void sweepPendingTasks();
}
