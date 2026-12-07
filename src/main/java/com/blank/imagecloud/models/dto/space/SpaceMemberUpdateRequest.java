package com.blank.imagecloud.models.dto.space;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.Setter;

/** 修改空间成员角色的请求，所有者角色不可通过该接口转移。 */
@Getter
@Setter
@Schema(description = "修改空间成员角色请求")
public class SpaceMemberUpdateRequest {

    /** 目标空间 ID。 */
    @NotNull
    @Positive
    @Schema(description = "目标空间 ID", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long spaceId;

    /** 目标成员用户 ID。 */
    @NotNull
    @Positive
    @Schema(description = "目标成员用户 ID", example = "42", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long userId;

    /** 新的成员角色，仅允许 EDITOR 或 VIEWER。 */
    @NotBlank
    @Pattern(regexp = "EDITOR|VIEWER")
    @Schema(description = "新的成员角色，EDITOR 可编辑，VIEWER 只读", allowableValues = {"EDITOR", "VIEWER"},
            example = "VIEWER")
    private String role;
}
