package com.blank.imagecloud.models.dto.image;

import com.blank.imagecloud.constant.ImageConstant;
import com.blank.imagecloud.models.dto.PageRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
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

    @Pattern(regexp = "latest|hottest", message = "排序方式只支持 latest 或 hottest")
    @Schema(description = "可选排序方式，latest 最新优先（默认），hottest 浏览量优先；精选随机轮换不受该参数影响",
            allowableValues = {"latest", "hottest"}, defaultValue = "latest")
    private String sortBy = ImageConstant.GALLERY_SORT_LATEST;

    @Schema(description = "可选创建时间下限，包含边界，无时区本地时间",
            type = "string", format = "local-date-time", example = "2026-11-01T00:00:00")
    private LocalDateTime createdAtStart;

    @Schema(description = "可选创建时间上限，包含边界，无时区本地时间",
            type = "string", format = "local-date-time", example = "2026-11-30T23:59:59")
    private LocalDateTime createdAtEnd;

    /**
     * 规整排序方式，空白使用最新优先，其余统一转小写后交由参数校验拦截非法值。
     *
     * @param sortBy 可选排序方式
     */
    public void setSortBy(String sortBy) {
        this.sortBy = sortBy == null || sortBy.isBlank()
                ? ImageConstant.GALLERY_SORT_LATEST
                : sortBy.strip().toLowerCase(Locale.ROOT);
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
