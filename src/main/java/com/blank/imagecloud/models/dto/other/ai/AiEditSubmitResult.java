package com.blank.imagecloud.models.dto.other.ai;

import lombok.Getter;
import lombok.Setter;

/**
 * 厂商任务提交结果。
 * 抠图等同步能力直接返回 completed=true，异步能力返回厂商任务 ID 供轮询。
 */
@Getter
@Setter
public class AiEditSubmitResult {

    /** 是否已同步完成并可直接取得结果。 */
    private boolean completed;

    /** 厂商异步任务 ID，同步完成时为空。 */
    private String providerTaskId;

    /** 同步完成时的结果图地址。 */
    private String resultUrl;

    /**
     * 构造同步完成的结果。
     *
     * @param resultUrl 结果图地址
     * @return 已完成的结果对象
     */
    public static AiEditSubmitResult completed(String resultUrl) {
        AiEditSubmitResult result = new AiEditSubmitResult();
        result.setCompleted(true);
        result.setResultUrl(resultUrl);
        return result;
    }

    /**
     * 构造需要轮询的异步任务结果。
     *
     * @param providerTaskId 厂商任务 ID
     * @return 待轮询的结果对象
     */
    public static AiEditSubmitResult pending(String providerTaskId) {
        AiEditSubmitResult result = new AiEditSubmitResult();
        result.setCompleted(false);
        result.setProviderTaskId(providerTaskId);
        return result;
    }
}
