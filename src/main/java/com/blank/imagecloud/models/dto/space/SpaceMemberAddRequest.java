package com.blank.imagecloud.models.dto.space;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.Setter;

/** 向团队空间添加成员的请求，目标空间由请求体指定。 */
@Getter
@Setter
@Schema(description = "添加空间成员请求")
public class SpaceMemberAddRequest {

    /** 目标空间 ID。 */
    @NotNull
    @Positive
    @Schema(description = "目标空间 ID", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long spaceId;

    /** 被添加的用户 ID。 */
    @NotNull
    @Positive
    @Schema(description = "被添加的用户 ID", example = "42", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long userId;

    /** 成员角色，仅允许 EDITOR 或 VIEWER。 */
    @NotBlank
    @Pattern(regexp = "EDITOR|VIEWER")
    @Schema(description = "成员角色，EDITOR 可编辑，VIEWER 只读", allowableValues = {"EDITOR", "VIEWER"},
            example = "EDITOR")
    private String role;
}
