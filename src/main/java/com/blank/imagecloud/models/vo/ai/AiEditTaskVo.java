package com.blank.imagecloud.models.vo.ai;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * AI 改图任务的状态与结果。
 * 结果地址指向 ai-tmp 临时对象，仅保留 24 小时。
 */
@Getter
@Setter
@Schema(description = "AI 改图任务")
public class AiEditTaskVo {

    @Schema(description = "任务 ID")
    private Long id;

    @Schema(description = "功能类型，EXPAND 扩图、MATTING 抠图、INPAINT 局部消除")
    private String feature;

    @Schema(description = "功能中文名称")
    private String featureLabel;

    @Schema(description = "任务状态，PENDING、RUNNING、SUCCEEDED、FAILED、CANCELED")
    private String status;

    @Schema(description = "结果图临时访问地址，仅成功时返回")
    private String resultUrl;

    @Schema(description = "提示词或参数摘要")
    private String prompt;

    @Schema(description = "本次预扣点数")
    private Integer pointsCost;

    @Schema(description = "失败原因，仅失败时返回")
    private String errorMessage;

    @Schema(description = "创建时间")
    private LocalDateTime createdAt;

    @Schema(description = "结束时间，仅成功或失败时返回")
    private LocalDateTime finishedAt;
}
