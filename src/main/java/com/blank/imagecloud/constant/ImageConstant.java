package com.blank.imagecloud.constant;

import java.time.Duration;
import java.util.List;

/** 图片字段约束、审核状态、存储相关常量以及图片分类闭集。 */
public final class ImageConstant {

    /** 图片展示名称上限，与 image.name 的 VARCHAR(64) 一致。 */
    public static final int NAME_MAX_LENGTH = 64;

    /** 图片名称中的汉字数量上限，避免中文标题过长。 */
    public static final int NAME_CJK_MAX_LENGTH = 10;

    /** 图片说明上限，与 image.description 的 VARCHAR(256) 一致。 */
    public static final int DESCRIPTION_MAX_LENGTH = 256;

    /** 单个图片分类的字符上限，与 image.categories JSON 数组元素长度一致。 */
    public static final int CATEGORY_MAX_LENGTH = 16;

    /** 单张图片允许挂载的分类数量上限，避免分类过多影响展示。 */
    public static final int CATEGORY_MAX_COUNT = 5;

    /** 单个标签的字符上限，与建表注释约定一致。 */
    public static final int TAG_MAX_LENGTH = 20;

    /** 图片来源地址上限，与 image.source_url 的 VARCHAR(512) 一致。 */
    public static final int SOURCE_URL_MAX_LENGTH = 512;

    /** 审核状态：未审核。 */
    public static final int AUDIT_STATUS_PENDING = 0;

    /** 审核状态：审核通过。管理员添加的图片直接使用该状态。 */
    public static final int AUDIT_STATUS_APPROVED = 1;

    /** 审核状态：审核不通过。 */
    public static final int AUDIT_STATUS_REJECTED = 2;

    /** 管理员创建或修改图片时自动通过所写入的审核信息。 */
    public static final String AUDIT_MESSAGE_ADMIN_AUTO_APPROVED = "管理员操作，自动通过";

    /** 审核信息上限，与 image.audit_message 的 VARCHAR(1024) 一致。 */
    public static final int AUDIT_MESSAGE_MAX_LENGTH = 1024;

    /** VIP 查看限制：无限制。 */
    public static final int VIP_ONLY_DISABLED = 0;

    /** 详情页限宽预览图的最大宽度，避免向无下载权益的用户下发完整原图。 */
    public static final int PREVIEW_MAX_WIDTH = 1600;

    /** 空间颜色筛选的默认容差，取值范围 0–100，越大召回越宽。 */
    public static final int COLOR_TOLERANCE_DEFAULT = 30;

    /** 颜色容差每提高 1 个点对应的色相角度，默认容差 30 约等于 ±54°。 */
    public static final double COLOR_HUE_DEGREES_PER_TOLERANCE = 1.8;

    /** 空间颜色筛选单次加载的候选图片上限，超出部分不参与本次匹配。 */
    public static final int SPACE_COLOR_CANDIDATE_LIMIT = 5000;

    /** 图片未关联空间时使用的默认对象存储前缀。 */
    public static final String DEFAULT_STORAGE_PREFIX = "images/";

    /** 关联空间时使用的对象存储前缀模板，参数为空间 ID。 */
    public static final String SPACE_STORAGE_PREFIX = "spaces/%d/";

    /** 图片分类闭集，对应 Unsplash 永久 Topics 的中文译名，顺序即前端页签顺序。 */
    public static final List<String> GALLERY_CATEGORIES = List.of(
            "壁纸", "自然", "人物", "动物", "建筑与室内", "旅行", "美食饮品", "科技",
            "纹理", "商业与办公", "健康与养生", "胶片", "实验", "时事", "心灵");

    /** 无主题或未指定分类时的兜底分类，不属于 Unsplash 主题闭集。 */
    public static final String CATEGORY_OTHER = "其它";

    /** 相关图片推荐允许返回的总条数上限。 */
    public static final int RELATED_IMAGE_TOTAL_MAX = 30;

    /** 相关图片推荐每页最大条数，默认值同为 10，避免前端一次拉取过多。 */
    public static final int RELATED_IMAGE_PAGE_SIZE_MAX = 10;

    /** 单次向 ES 预取的候选数量，在 30 条上限外留出回填过滤余量。 */
    public static final int RELATED_CANDIDATE_SIZE = 40;

    /**
     * 相关推荐中标签命中的权重倍数。
     * 四个维度仅保持「标签 &gt; 分类 &gt; 名称 &gt; 说明」的轻微梯度，不做数量级放大：
     * terms 与 match 的原始得分量级本身不同，权重过高会让单一维度直接碾压其余维度。
     */
    public static final float RELATED_WEIGHT_TAGS = 2F;

    /** 相关推荐中分类命中的权重倍数，略低于标签。 */
    public static final float RELATED_WEIGHT_CATEGORIES = 1.5F;

    /** 相关推荐中名称命中的权重倍数，略低于分类。 */
    public static final float RELATED_WEIGHT_NAME = 1.2F;

    /** 相关推荐中说明命中的权重倍数，权重最低，仅用于同分时的微调。 */
    public static final float RELATED_WEIGHT_DESCRIPTION = 1F;

    /** 相关推荐结果在 Redis 中的缓存键前缀，后接源图片 ID。 */
    public static final String RELATED_CACHE_KEY_PREFIX = "imagecloud:image:related:";

    /** 相关推荐检索允许使用的最大标签数量，避免查询子句过多。 */
    public static final int RELATED_MAX_QUERY_TAGS = 20;

    /** 公共图库搜索关键词的长度上限，避免一次提交过长的检索串。 */
    public static final int SEARCH_KEYWORD_MAX_LENGTH = 64;

    /** 公共图库搜索结果窗口上限，与 Elasticsearch 默认 max_result_window 保持一致。 */
    public static final int SEARCH_RESULT_WINDOW_MAX = 10000;

    /** 公共图库搜索排序：综合相关度。 */
    public static final String SEARCH_SORT_RELEVANCE = "relevance";

    /** 公共图库搜索排序：最新优先。 */
    public static final String SEARCH_SORT_LATEST = "latest";

    /** 关键词搜索中标签命中的权重倍数，标签是三字以上主题词最直接的表述。 */
    public static final float SEARCH_WEIGHT_TAGS = 6F;

    /** 关键词搜索中分类命中的权重倍数，分类来自主题闭集，命中即高度相关。 */
    public static final float SEARCH_WEIGHT_CATEGORIES = 4F;

    /** 关键词搜索中名称命中的权重倍数。 */
    public static final float SEARCH_WEIGHT_NAME = 3F;

    /** 关键词搜索中名称整串短语命中的额外权重，用于压制分词后的零散命中。 */
    public static final float SEARCH_WEIGHT_NAME_PHRASE = 2F;

    /** 关键词搜索中说明命中的权重倍数，权重最低，仅用于扩大召回。 */
    public static final float SEARCH_WEIGHT_DESCRIPTION = 1F;

    /** 公共图库排序方式：最新优先，默认值。 */
    public static final String GALLERY_SORT_LATEST = "latest";

    /** 公共图库排序方式：浏览量优先。 */
    public static final String GALLERY_SORT_HOTTEST = "hottest";

    /** 公共图库分页缓存键前缀，后接查询参数的 MD5，避免中文分类直接出现在键名中。 */
    public static final String GALLERY_PAGE_CACHE_KEY_PREFIX = "imagecloud:gallery:page:";

    /** 公共图库分页缓存键版本号，筛选语义变化时递增以废弃旧键。 */
    public static final String GALLERY_PAGE_CACHE_VERSION = "v1";

    /** 公共图库分页缓存允许的最大页码，覆盖多数用户的无限滚动深度，更深的页面命中率过低直接查询数据库。 */
    public static final int GALLERY_PAGE_CACHE_MAX_PAGE = 5;

    /** 公共图库分页缓存有效期，写入时额外附加 0-9 秒随机抖动避免同时过期。 */
    public static final Duration GALLERY_PAGE_CACHE_TTL = Duration.ofMinutes(5);

    /** 空结果缓存有效期，短于正常结果，避免新审核通过的图片被长时间遮挡。 */
    public static final Duration GALLERY_PAGE_CACHE_EMPTY_TTL = Duration.ofSeconds(10);

    /** 精选随机排序种子键，全局共享；过期即生成新种子，所有用户在同一窗口内看到同一顺序。 */
    public static final String FEATURED_SEED_KEY = "imagecloud:gallery:featured-seed";

    /** 精选随机排序种子的轮换周期，每 30 分钟更换一颗新种子。 */
    public static final Duration FEATURED_SEED_TTL = Duration.ofMinutes(30);

    private ImageConstant() {
    }
}
