package com.blank.imagecloud.models.dto.other.image;

import lombok.Getter;
import lombok.Setter;

/**
 * 浏览量增量刷库的内部载体，仅承载图片 ID 与待累加的增量，不参与 HTTP 请求绑定。
 */
@Getter
@Setter
public class ViewCountDelta {

    /**
     * 目标图片 ID。
     */
    private Long id;

    /**
     * 本次待累加到 view_count 的增量，恒为正数。
     */
    private long delta;

    /**
     * 构造一条图片浏览量增量。
     *
     * @param id 目标图片 ID
     * @param delta 待累加的正增量
     */
    public ViewCountDelta(Long id, long delta) {
        this.id = id;
        this.delta = delta;
    }
}
