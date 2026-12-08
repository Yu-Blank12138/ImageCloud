package com.blank.imagecloud.models.dto.other.ai;

import com.blank.imagecloud.constant.AiEditTaskStatus;
import lombok.Getter;
import lombok.Setter;

/**
 * 厂商异步任务的轮询结果。
 */
@Getter
@Setter
public class AiEditPollResult {

    /** 当前任务状态，只会是 RUNNING、SUCCEEDED 或 FAILED。 */
    private AiEditTaskStatus status;

    /** 成功时的结果图地址。 */
    private String resultUrl;

    /** 失败时的错误码。 */
    private String errorCode;

    /** 失败原因。 */
    private String errorMessage;
}
