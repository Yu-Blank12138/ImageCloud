package com.blank.imagecloud.models.vo.image;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

/** 用户可见图片分页查询的结果。 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "用户可见图片分页结果")
public class ImagePageVo {
    @Schema(description = "当前页的图片详情，按当前排序方式排列")
    List<ImageVo> records;

    @Schema(description = "当前用户可见且符合筛选条件的图片总数；关键词搜索时为索引统计值，可能略滞后于数据库",
            example = "42")
    long total;

    @Schema(description = "当前页码，从 1 开始", example = "1")
    int page;

    @Schema(description = "每页条数", example = "20")
    int pageSize;
}
