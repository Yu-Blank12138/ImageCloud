package com.blank.imagecloud.models.dto.image;

import com.blank.imagecloud.constant.ImageConstant;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.util.Locale;

/** 公共图库关键词搜索条件，复用用户查询的筛选字段并额外要求关键词。 */
@Getter
@Setter
@Schema(description = "公共图库关键词搜索条件，以 JSON 请求体提交")
public class ImageSearchRequest extends ImageQueryRequest {

    @NotBlank(message = "搜索关键词不能为空")
    @Size(max = ImageConstant.SEARCH_KEYWORD_MAX_LENGTH)
    @Schema(description = "搜索关键词，按标签、分类、名称与说明的相关度召回，最多 64 字符",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "海边 日落")
    private String keyword;

    @Pattern(regexp = "relevance|latest", message = "排序方式只支持 relevance 或 latest")
    @Schema(description = "可选排序方式，relevance 综合相关度（默认），latest 最新优先",
            allowableValues = {"relevance", "latest"}, defaultValue = "relevance")
    private String sort = ImageConstant.SEARCH_SORT_RELEVANCE;

    /**
     * 规整关键词，连续空白折叠为单个空格，空白值交由参数校验拦截。
     *
     * @param keyword 搜索关键词
     */
    public void setKeyword(String keyword) {
        this.keyword = keyword == null || keyword.isBlank()
                ? null
                : keyword.strip().replaceAll("\\s+", " ");
    }

    /**
     * 规整排序方式，空白使用综合相关度，其余统一转小写后交由参数校验拦截非法值。
     *
     * @param sort 可选排序方式
     */
    public void setSort(String sort) {
        this.sort = sort == null || sort.isBlank()
                ? ImageConstant.SEARCH_SORT_RELEVANCE
                : sort.strip().toLowerCase(Locale.ROOT);
    }
}
