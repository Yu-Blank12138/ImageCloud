package com.blank.imagecloud.models.vo.image;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

/** 收藏切换结果，前端据此校准心形按钮状态。 */
@Getter
@Setter
@Schema(description = "收藏切换结果")
public class FavoriteToggleVo {

    @Schema(description = "切换后的收藏状态，true 已收藏，false 已取消", requiredMode = Schema.RequiredMode.REQUIRED)
    private Boolean favorited;
}