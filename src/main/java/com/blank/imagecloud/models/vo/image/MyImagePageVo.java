package com.blank.imagecloud.models.vo.image;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;

import java.util.List;

/** 我的图片分页查询结果。 */
@Value
@Schema(description = "我的图片分页结果")
public class MyImagePageVo {
    @Schema(description = "当前页的图片详情，按图片 ID 倒序")
    List<MyImageVo> records;

    @Schema(description = "当前用户上传且符合筛选条件的图片总数", example = "12")
    long total;

    @Schema(description = "当前页码，从 1 开始", example = "1")
    int page;

    @Schema(description = "每页条数", example = "12")
    int pageSize;
}
