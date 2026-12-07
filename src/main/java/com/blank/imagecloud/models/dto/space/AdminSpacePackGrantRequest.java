package com.blank.imagecloud.models.dto.space;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.Setter;

/** 管理员手工为空间发放扩容容量的请求。 */
@Getter
@Setter
@Schema(description = "管理员发放空间扩容请求")
public class AdminSpacePackGrantRequest {

    /** 目标空间 ID。 */
    @NotNull
    @Positive
    @Schema(description = "目标空间 ID", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long spaceId;

    /** 本次发放的扩容字节数。 */
    @NotNull
    @Positive
    @Schema(description = "本次发放的扩容字节数", example = "10737418240", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long capacityBytesDelta;
}
