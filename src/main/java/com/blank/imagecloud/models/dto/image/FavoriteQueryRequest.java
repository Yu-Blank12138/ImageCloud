package com.blank.imagecloud.models.dto.image;

import com.blank.imagecloud.models.dto.PageRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

/** 我的收藏分页查询条件，收藏用户固定为当前登录用户，仅接受分页参数。 */
@Getter
@Setter
@Schema(description = "我的收藏分页查询条件，收藏用户固定为当前登录用户")
public class FavoriteQueryRequest extends PageRequest {
}