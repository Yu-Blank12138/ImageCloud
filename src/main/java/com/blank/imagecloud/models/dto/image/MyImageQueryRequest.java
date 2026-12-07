package com.blank.imagecloud.models.dto.image;

import com.blank.imagecloud.constant.ImageConstant;
import com.blank.imagecloud.models.dto.PageRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/**
 * 我的图库分页查询条件，通过 JSON 请求体提交。
 * 上传者固定为当前登录用户，不提供上传者条件，避免越权查看他人未公开图片。
 */
@Getter
@Setter
@Schema(description = "我的图片分页查询条件，上传者固定为当前登录用户")
public class MyImageQueryRequest extends PageRequest {

    /** 按图片名称的字面片段进行包含匹配。 */
    @Size(max = ImageConstant.NAME_MAX_LENGTH)
    @Schema(description = "可选名称片段，最多 64 个字符，按字面包含匹配", example = "海边")
    private String name;

    /** 按所属空间 ID 精确匹配，省略表示不按空间筛选。 */
    @Min(1)
    @Schema(description = "可选所属空间 ID，省略表示查询本人全部图片", example = "1")
    private Long spaceId;

    /** 按大分类精确匹配。 */
    @Size(max = ImageConstant.CATEGORY_MAX_LENGTH)
    @Schema(description = "可选分类，精确匹配，最多 16 个字符", example = "风景")
    private String category;

    /** 审核状态按枚举值精确匹配。 */
    @Min(0)
    @Max(2)
    @Schema(description = "可选审核状态，精确匹配，0 待审核，1 已通过，2 未通过",
            allowableValues = {"0", "1", "2"})
    private Integer auditStatus;

    /**
     * 规整名称搜索条件，空白表示未指定条件。
     *
     * @param name 前端提交的可选名称片段
     */
    public void setName(String name) {
        this.name = name == null || name.isBlank() ? null : name.strip();
    }

    /**
     * 规整分类搜索条件，空白表示未指定条件。
     *
     * @param category 前端提交的可选分类
     */
    public void setCategory(String category) {
        this.category = category == null || category.isBlank() ? null : category.strip();
    }
}
