package com.blank.imagecloud.models.vo.space;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

/** 平台角色的空间配额策略。 */
@Getter
@Setter
@Schema(description = "空间配额策略")
public class SpaceQuotaPolicyVo {

    @Schema(description = "平台角色", allowableValues = {"USER", "VIP", "ADMIN"}, example = "USER")
    String platformRole;

    @Schema(description = "可创建团队空间数量上限，-1 表示不限", example = "1")
    Integer maxTeamSpaces;

    @Schema(description = "个人空间默认容量，单位字节，-1 表示不限", example = "5368709120")
    Long personalCapacityBytes;

    @Schema(description = "团队空间默认容量，单位字节，-1 表示不限", example = "10737418240")
    Long teamCapacityBytes;
}
