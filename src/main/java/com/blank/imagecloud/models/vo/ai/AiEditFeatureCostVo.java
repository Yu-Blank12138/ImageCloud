package com.blank.imagecloud.models.vo.ai;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

/**
 * 单个 AI 改图功能的点数消耗与可生成次数。
 */
@Getter
@Setter
@Schema(description = "AI 改图功能点数")
public class AiEditFeatureCostVo {

    @Schema(description = "功能类型")
    private String feature;

    @Schema(description = "功能中文名称")
    private String label;

    @Schema(description = "单次消耗点数")
    private Integer points;

    @Schema(description = "按剩余点数可生成的次数，管理员为 -1 表示不限")
    private Integer remainingTimes;
}
