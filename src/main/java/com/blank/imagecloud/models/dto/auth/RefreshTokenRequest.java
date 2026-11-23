package com.blank.imagecloud.models.dto.auth;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;

/** 使用刷新令牌换取新访问令牌的请求。 */
@Getter
@Schema(description = "刷新访问令牌请求")
public class RefreshTokenRequest {
    @NotBlank
    @Size(max = 4096)
    @Schema(description = "登录时签发的刷新令牌", format = "password", accessMode = Schema.AccessMode.WRITE_ONLY)
    private String refreshToken;
}
