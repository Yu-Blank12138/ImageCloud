package com.blank.imagecloud.models.vo.others;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

/**
 * 批量导入过程中单张图片的失败原因，供前端在结束面板展示。
 */
@Getter
@Setter
@Schema(description = "批量导入失败明细")
public class ImportFailureVo {

    /**
     * 该图片在本次候选列表中的序号，从 1 开始。
     */
    @Schema(description = "候选序号，从 1 开始", example = "3")
    private Integer index;

    /**
     * 图片名称，可能为空。
     */
    @Schema(description = "图片名称", nullable = true)
    private String name;

    /**
     * 失败原因，例如下载超时、格式不支持或上传失败。
     */
    @Schema(description = "失败原因", example = "图片下载超时")
    private String reason;
}
