package com.blank.imagecloud.models.vo.image;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

/** 我的收藏分页结果，按收藏时间倒序；失效图片保留在列表中并降级为占位项。 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "我的收藏分页查询结果")
public class FavoriteImagePageVo {

    @Schema(description = "当前页收藏图片列表，失效图片以 available=false 的占位项返回", requiredMode = Schema.RequiredMode.REQUIRED)
    private List<FavoriteImageVo> records;

    @Schema(description = "收藏记录总数，含已失效但保留关系的图片", example = "12")
    private long total;

    @Schema(description = "当前页码，从 1 开始", example = "1")
    private int page;

    @Schema(description = "每页条数", example = "20")
    private int pageSize;
}