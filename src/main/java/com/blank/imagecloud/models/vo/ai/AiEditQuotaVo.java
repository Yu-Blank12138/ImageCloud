package com.blank.imagecloud.models.vo.ai;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

/**
 * AI 改图月度额度与各功能点数消耗。
 */
@Getter
@Setter
@Schema(description = "AI 改图额度")
public class AiEditQuotaVo {

    @Schema(description = "每月可用点数，管理员为不限")
    private Integer monthlyPoints;

    @Schema(description = "当月已占用点数")
    private Integer usedPoints;

    @Schema(description = "当月剩余点数，管理员为 -1 表示不限")
    private Integer remainingPoints;

    @Schema(description = "当前账号是否具备 AI 改图权限")
    private Boolean available;

    @Schema(description = "各功能点数与可生成次数")
    private List<AiEditFeatureCostVo> features;
}
