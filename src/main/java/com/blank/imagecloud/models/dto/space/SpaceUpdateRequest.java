package com.blank.imagecloud.models.dto.space;

import com.blank.imagecloud.constant.SpaceConstant;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/** 修改空间名称的请求，目标空间 ID 放在请求体中。 */
@Getter
@Setter
@Schema(description = "修改空间请求")
public class SpaceUpdateRequest {

    /** 目标空间 ID。 */
    @NotNull
    @Positive
    @Schema(description = "目标空间 ID", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long id;

    /** 新的空间名称。 */
    @NotBlank
    @Size(max = SpaceConstant.NAME_MAX_LENGTH)
    @Schema(description = "新的空间名称，最多 32 个字符", example = "设计素材库")
    private String name;

    /**
     * 规整空间名称首尾空白。
     *
     * @param name 提交的空间名称
     */
    public void setName(String name) {
        this.name = name == null ? null : name.strip();
    }
}
