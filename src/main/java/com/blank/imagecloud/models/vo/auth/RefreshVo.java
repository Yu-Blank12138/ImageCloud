package com.blank.imagecloud.models.vo.auth;

import com.blank.imagecloud.models.vo.user.LoginUserVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 刷新令牌后返回的新访问令牌与最新用户资料。 */
@Getter
@RequiredArgsConstructor
@Schema(description = "刷新访问令牌结果")
public class RefreshVo {
    @Schema(description = "新签发的 RS256 JWT 访问令牌")
    private final String accessToken;

    @Schema(description = "访问令牌类型", example = "Bearer")
    private final String tokenType;

    @Schema(description = "新访问令牌有效期，单位为秒", example = "900")
    private final long expiresIn;

    @Schema(description = "当前登录用户的基础资料")
    private final LoginUserVo user;
}
