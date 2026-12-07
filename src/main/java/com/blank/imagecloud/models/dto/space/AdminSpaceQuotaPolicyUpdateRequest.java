package com.blank.imagecloud.models.dto.space;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import lombok.Setter;

/** 管理员调整角色空间配额策略的请求。 */
@Getter
@Setter
@Schema(description = "管理员调整空间配额策略请求")
public class AdminSpaceQuotaPolicyUpdateRequest {

    /** 目标平台角色。 */
    @NotBlank
    @Pattern(regexp = "USER|VIP|ADMIN")
    @Schema(description = "目标平台角色", allowableValues = {"USER", "VIP", "ADMIN"}, example = "USER")
    private String platformRole;

    /** 可创建团队空间数量上限，-1 表示不限。 */
    @NotNull
    @Min(-1)
    @Schema(description = "可创建团队空间数量上限，-1 表示不限", example = "1")
    private Integer maxTeamSpaces;

    /** 个人空间默认容量，-1 表示不限。 */
    @NotNull
    @Min(-1)
    @Schema(description = "个人空间默认容量，单位字节，-1 表示不限", example = "5368709120")
    private Long personalCapacityBytes;

    /** 团队空间默认容量，-1 表示不限。 */
    @NotNull
    @Min(-1)
    @Schema(description = "团队空间默认容量，单位字节，-1 表示不限", example = "10737418240")
    private Long teamCapacityBytes;
}
