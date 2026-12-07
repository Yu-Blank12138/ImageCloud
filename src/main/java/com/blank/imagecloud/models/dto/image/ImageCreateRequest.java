package com.blank.imagecloud.models.dto.image;

import com.blank.imagecloud.constant.ImageConstant;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.constraints.URL;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

/**
 * 创建图片时提交的元数据，通过 JSON 请求体提交。
 * 先调用上传接口获得 imageUrl，审核字段由服务端赋值。
 */
@Getter
@Setter
@Schema(description = "创建图片请求")
public class ImageCreateRequest {


    /** 上传接口返回的原图 URL，与 imageMeta 成对提交。 */
    @URL(protocol = "https")
    @Size(max = 2048)
    @NotBlank
    @Schema(description = "上传接口返回的 imageUrl，须指向项目图片存储路径，必填", format = "uri")
    private String imageUrl;

    /**
     * 上传接口返回的图片属性，与 imageUrl 成对提交。
     * 服务端直接使用这些属性写入图片信息，不再回读对象存储。
     */
    @Valid
    @NotNull
    @Schema(description = "上传接口返回的图片属性，提交 imageUrl 时必填")
    private ImageUploadMetaRequest imageMeta;

    /** 上传结果的服务端签名，用户和管理员创建图片时均须原样回传。 */
    @NotBlank
    @Size(max = 1024)
    @Schema(description = "共用上传接口返回的 signature，用户和管理员创建图片时均必填")
    private String signature;

    /** 所属空间 ID，省略或为空表示上传到公共图库并进入待审核流程。 */
    @Min(1)
    @Schema(description = "所属空间 ID，省略或为空表示上传到公共图库；提供时要求当前用户具备空间写入权限，"
            + "图片直接免审核且仅空间成员可见", example = "1", nullable = true)
    private Long spaceId;

    /** 图片展示名称，必填。 */
    @NotBlank
    @Size(max = ImageConstant.NAME_MAX_LENGTH)
    @Schema(description = "图片展示名称，最多 64 个字符，中文最多 10 个字", example = "海边日落")
    private String name;

    /** 图片说明，可省略。 */
    @Size(max = ImageConstant.DESCRIPTION_MAX_LENGTH)
    @Schema(description = "图片说明，最多 256 个字符", nullable = true)
    private String description;

    /** 图片分类列表，可省略，省略或为空时按「其它」处理。 */
    @Size(max = ImageConstant.CATEGORY_MAX_COUNT)
    @Schema(description = "图片分类列表，最多 5 个，元素须为固定分类；省略或为空时按「其它」处理", nullable = true)
    private List<@Size(max = ImageConstant.CATEGORY_MAX_LENGTH) String> categories;

    /**
     * 标签列表，使用 JSON 字符串数组提交。
     * 服务端会去除首尾空白、过滤空标签并去重。
     */
    @Schema(description = "标签列表，使用 JSON 字符串数组提交，单个标签最多 20 个字符", nullable = true)
    private List<@Size(max = ImageConstant.TAG_MAX_LENGTH) String> tags;

    /** VIP 查看限制，0 无限制，1 仅有效 VIP 可查看，默认 0。 */
    @Min(0)
    @Max(1)
    @Schema(description = "VIP 查看限制，0 无限制，1 仅有效 VIP 可查看", defaultValue = "0",
            allowableValues = {"0", "1"}, nullable = true)
    private Integer vipOnly;

    /**
     * 规整图片名称首尾空白，保留 null 交由校验处理。
     *
     * @param name 提交的图片名称
     */
    public void setName(String name) {
        this.name = name == null ? null : name.strip();
    }

    /**
     * 规整图片说明首尾空白，空白字符串按未填写处理。
     *
     * @param description 提交的图片说明
     */
    public void setDescription(String description) {
        this.description = description == null || description.isBlank() ? null : description.strip();
    }
}
