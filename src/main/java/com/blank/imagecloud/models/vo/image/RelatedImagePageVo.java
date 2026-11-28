package com.blank.imagecloud.models.vo.image;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;

import java.util.List;

/** 详情页相关图片的分页结果。 */
@Value
@Schema(description = "相关图片分页结果")
public class RelatedImagePageVo {

    @Schema(description = "当前页的相关图片卡片，按相关度倒序")
    List<ImageVo> records;

    @Schema(description = "当前页码，从 1 开始", example = "1")
    int page;

    @Schema(description = "每页条数", example = "10")
    int pageSize;

    @Schema(description = "是否还有下一页；累计达到 30 条后固定为 false")
    boolean hasMore;
}
