package com.blank.imagecloud.models.dto.other.importer;

import lombok.Getter;
import lombok.Setter;

import java.util.List;

/**
 * 批量导入时提交给图片服务的入库数据，仅包含已转存到对象存储后的字段。
 */
@Getter
@Setter
public class ImageImportItem {

    /**
     * 图片展示名称，最多 64 个字符。
     *
     * <p>导入来源为英文描述，正常情况下不会触发中文数量上限。</p>
     */
    private String name;

    /**
     * 图片说明，最多 256 个字符。
     */
    private String description;

    /**
     * 图片分类列表，元素取自分类闭集，最多 5 个；无主题时为 ["其它"]。
     */
    private List<String> categories;

    /**
     * 图片标签列表，每个标签最多 20 个字符。
     */
    private List<String> tags;

    /**
     * 图片原始页面地址，仅管理员批量导入写入。
     */
    private String sourceUrl;

    /**
     * 原图 COS 对象键。
     */
    private String originalObjectKey;

    /**
     * 展示用压缩图 COS 对象键。
     */
    private String thumbnailObjectKey;

    /**
     * 原始文件名，最多 255 个字符。
     */
    private String originalFilename;

    /**
     * 原图实际格式，由数据万象识别。
     */
    private String format;

    /**
     * 原图文件大小，单位字节。
     */
    private Long fileSize;

    /**
     * 原图宽度，单位像素。
     */
    private Integer width;

    /**
     * 原图高度，单位像素。
     */
    private Integer height;
}
