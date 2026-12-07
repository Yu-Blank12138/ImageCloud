package com.blank.imagecloud.models.dto.space;

import com.blank.imagecloud.models.dto.PageRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/** 管理员空间列表的筛选条件，与分页参数一起通过 URL 查询参数提交。 */
@Getter
@Setter
@Schema(description = "管理员空间分页查询条件")
public class AdminSpaceQueryRequest extends PageRequest {

    /** 按所有者用户 ID 精确匹配。 */
    @Positive
    @Schema(description = "可选所有者用户 ID，精确匹配", example = "42")
    private Long ownerId;

    /** 按空间类型精确匹配。 */
    @Pattern(regexp = "PERSONAL|TEAM")
    @Schema(description = "可选空间类型，PERSONAL 个人，TEAM 团队", allowableValues = {"PERSONAL", "TEAM"})
    private String spaceType;

    /** 按空间名称字面片段包含匹配。 */
    @Size(max = 32)
    @Schema(description = "可选空间名称片段，按字面包含匹配", example = "素材")
    private String name;

    /**
     * 规整空间名称片段，空白表示不筛选。
     *
     * @param name 前端提交的名称片段
     */
    public void setName(String name) {
        this.name = name == null || name.isBlank() ? null : name.strip();
    }
}
