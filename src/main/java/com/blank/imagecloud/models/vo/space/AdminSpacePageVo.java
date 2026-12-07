package com.blank.imagecloud.models.vo.space;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;

import java.util.List;

/** 管理员空间分页查询结果。 */
@Value
@Schema(description = "管理员空间分页结果")
public class AdminSpacePageVo {

    @Schema(description = "当前页的空间信息，按空间 ID 倒序")
    List<AdminSpaceVo> records;

    @Schema(description = "符合筛选条件的空间总数", example = "12")
    long total;

    @Schema(description = "当前页码，从 1 开始", example = "1")
    int page;

    @Schema(description = "每页条数", example = "20")
    int pageSize;
}
