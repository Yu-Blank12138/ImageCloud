package com.blank.imagecloud.models.vo.others;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

/**
 * 批量导入进度事件，通过 SSE 逐条推送给前端驱动进度条。
 */
@Getter
@Setter
@Schema(description = "批量导入进度")
public class ImportProgressVo {

    /**
     * 当前阶段：SEARCH 抓取搜索页，DETAIL 补全详情，IMPORT 下载入库，DONE 结束。
     */
    @Schema(description = "当前阶段", example = "IMPORT")
    private String phase;

    /**
     * 整体进度百分比，范围 0-100，失败条目同样计入进度。
     */
    @Schema(description = "进度百分比，0-100", example = "45")
    private Integer percent;

    /**
     * 已处理数量，包含成功、失败和跳过的条目。
     */
    @Schema(description = "已处理数量")
    private Integer processed;

    /**
     * 本次任务需要处理的候选图片总数。
     */
    @Schema(description = "候选图片总数")
    private Integer total;

    /**
     * 已成功入库数量。
     */
    @Schema(description = "成功入库数量")
    private Integer succeeded;

    /**
     * 失败数量。
     */
    @Schema(description = "失败数量")
    private Integer failed;

    /**
     * 阶段说明或错误提示，供前端展示在进度条下方。
     */
    @Schema(description = "阶段说明", nullable = true)
    private String message;

    /**
     * 失败明细，仅在结束事件中返回，最多保留前 20 条。
     */
    @Schema(description = "失败明细，仅结束事件返回", nullable = true)
    private List<ImportFailureVo> failures;
}
