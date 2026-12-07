package com.blank.imagecloud.models.dto.space;

import com.blank.imagecloud.constant.SpaceConstant;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/** 创建团队空间的请求，个人空间由服务端自动创建，不接受客户端提交。 */
@Getter
@Setter
@Schema(description = "创建团队空间请求")
public class SpaceCreateRequest {

    /** 空间名称，同一用户下不允许重复。 */
    @NotBlank
    @Size(max = SpaceConstant.NAME_MAX_LENGTH)
    @Schema(description = "空间名称，最多 32 个字符", example = "设计素材库")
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
