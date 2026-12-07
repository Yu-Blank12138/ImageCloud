package com.blank.imagecloud.constant;

/**
 * AI 改图任务状态。
 * PENDING 与 RUNNING 计入用户并发占用，FAILED 与 CANCELED 不消耗月度点数。
 */
public enum AiEditTaskStatus {

    /** 已入库，等待线程池调度。 */
    PENDING,

    /** 已提交厂商，正在生成或轮询结果。 */
    RUNNING,

    /** 生成成功，结果已转存到临时目录。 */
    SUCCEEDED,

    /** 生成失败，点数自动释放。 */
    FAILED,

    /** 用户主动取消或连接中断，点数自动释放。 */
    CANCELED
}
