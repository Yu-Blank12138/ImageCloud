package com.blank.imagecloud.utils.manager.ai;

import com.blank.imagecloud.constant.AiEditProvider;
import com.blank.imagecloud.models.dto.other.ai.AiEditPollResult;
import com.blank.imagecloud.models.dto.other.ai.AiEditSubmitResult;
import com.blank.imagecloud.models.dto.other.ai.AiImageEditCommand;

/**
 * 图像编辑厂商适配接口。
 * 新增厂商时实现该接口并注册为 Spring Bean，服务层按 {@link #type()} 选择实现。
 */
public interface AiImageEditProvider {

    /**
     * 返回实现的厂商类型。
     *
     * @return 厂商枚举
     */
    AiEditProvider type();

    /**
     * 提交编辑任务。
     * 同步能力直接返回结果地址，异步能力返回厂商任务 ID 供后续轮询。
     *
     * @param command 编辑参数与输入图地址
     * @return 提交结果
     */
    AiEditSubmitResult submit(AiImageEditCommand command);

    /**
     * 轮询异步任务状态。
     * 仅对提交时返回 pending 的实现调用。
     *
     * @param providerTaskId 厂商任务 ID
     * @return 当前状态与结果
     */
    AiEditPollResult poll(String providerTaskId);

}
