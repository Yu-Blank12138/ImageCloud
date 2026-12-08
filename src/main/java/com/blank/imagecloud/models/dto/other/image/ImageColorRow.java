package com.blank.imagecloud.models.dto.other.image;

import lombok.Getter;
import lombok.Setter;

/** 空间颜色筛选的候选行，仅包含图片 ID 与主色调，用于内存匹配与排序。 */
@Getter
@Setter
public class ImageColorRow {

    /** 图片 ID。 */
    private Long id;

    /** 数据万象主色调，0xRRGGBB。 */
    private Integer mainColor;
}
