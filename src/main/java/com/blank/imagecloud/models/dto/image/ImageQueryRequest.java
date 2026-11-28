package com.blank.imagecloud.models.dto.image;

import com.blank.imagecloud.constant.ImageConstant;
import com.blank.imagecloud.models.dto.PageRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

/** 用户图片查询条件，所有已提供的条件同时生效，审核范围由服务端固定。 */
@Getter
@Setter
@Schema(description = "用户图片分页查询条件，以 JSON 请求体提交")
public class ImageQueryRequest extends PageRequest {
    @Schema(description = "可选所属空间名称，空白表示不筛选；空间服务接入前，提交非空名称返回业务码 5030")
    private String spaceName;

    @Size(max = ImageConstant.NAME_MAX_LENGTH)
    @Schema(description = "可选名称片段，按字面包含匹配，最多 64 字符")
    private String name;

    @Size(max = ImageConstant.CATEGORY_MAX_LENGTH)
    @Schema(description = "可选大分类，精确匹配，最多 16 字符")
    private String category;

    @Schema(description = "可选标签列表，全部标签同时匹配；空数组表示不筛选")
    private List<@NotBlank @Size(max = ImageConstant.TAG_MAX_LENGTH) String> tags;

    @Size(max = 10)
    @Schema(description = "可选图片格式，转为小写后精确匹配", example = "jpeg")
    private String format;

    @Min(0)
    @Max(1)
    @Schema(description = "可选 VIP 限制，0 无限制，1 仅有效 VIP；不改变当前用户可见范围",
            allowableValues = {"0", "1"})
    private Integer vipOnly;

    @Schema(description = "可选创建时间下限，包含边界，无时区本地时间",
            type = "string", format = "local-date-time", example = "2026-11-01T00:00:00")
    private LocalDateTime createdAtStart;

    @Schema(description = "可选创建时间上限，包含边界，无时区本地时间",
            type = "string", format = "local-date-time", example = "2026-11-30T23:59:59")
    private LocalDateTime createdAtEnd;

    /**
     * 规整空间名称，空白表示不筛选，名称与内部空间 ID 的关联由空间服务负责。
     *
     * @param spaceName 可选的所属空间名称
     */
    public void setSpaceName(String spaceName) {
        this.spaceName = spaceName == null || spaceName.isBlank() ? null : spaceName.strip();
    }

    /**
     * 规整名称，空白表示不筛选。
     *
     * @param name 可选名称片段
     */
    public void setName(String name) {
        this.name = name == null || name.isBlank() ? null : name.strip();
    }

    /**
     * 规整分类，空白表示不筛选。
     *
     * @param category 可选大分类
     */
    public void setCategory(String category) {
        this.category = category == null || category.isBlank() ? null : category.strip();
    }

    /**
     * 规整格式，使用与存储一致的小写，空白表示不筛选。
     *
     * @param format 可选格式
     */
    public void setFormat(String format) {
        this.format = format == null || format.isBlank() ? null : format.strip().toLowerCase(Locale.ROOT);
    }
}
