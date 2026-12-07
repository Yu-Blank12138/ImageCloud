package com.blank.imagecloud.models.dto.space;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.Setter;

/**
 * 管理员覆盖单个空间容量上限的请求。
 * 提交 -1 表示不限；提交 null 表示清除覆盖，恢复按角色策略与扩展包计算。
 */
@Getter
@Setter
@Schema(description = "管理员覆盖空间容量上限请求")
public class AdminSpaceCapacityUpdateRequest {

    /** 目标空间 ID。 */
    @NotNull
    @Positive
    @Schema(description = "目标空间 ID", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long id;

    /** 容量覆盖值，-1 表示不限，null 表示清除覆盖。 */
    @Min(-1)
    @Schema(description = "容量覆盖值，单位字节，-1 表示不限，null 表示清除覆盖", example = "10737418240",
            nullable = true)
    private Long capacityOverrideBytes;
}
