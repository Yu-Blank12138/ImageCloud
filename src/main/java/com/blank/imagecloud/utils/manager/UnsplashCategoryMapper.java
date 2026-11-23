package com.blank.imagecloud.utils.manager;

import com.blank.imagecloud.constant.ImageConstant;
import com.blank.imagecloud.utils.TextUtils;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 将 Unsplash 的英文主题与常见搜索关键词映射为 16 个字符以内的中文分类。
 * 未命中映射时退化为截断后的查询关键词，保证分类始终来自用户输入。
 */
public final class UnsplashCategoryMapper {

    /** Unsplash 官方主题标题到中文分类的映射，键统一为小写。 */
    private static final Map<String, String> TOPIC_CATEGORIES = Map.ofEntries(
            Map.entry("nature", "自然"),
            Map.entry("animals", "动物"),
            Map.entry("wallpapers", "壁纸"),
            Map.entry("architecture & interiors", "建筑"),
            Map.entry("architecture", "建筑"),
            Map.entry("interiors", "室内"),
            Map.entry("travel", "旅行"),
            Map.entry("places", "地点"),
            Map.entry("people", "人物"),
            Map.entry("food & drink", "美食"),
            Map.entry("arts & culture", "艺术"),
            Map.entry("business & work", "商业"),
            Map.entry("health & wellness", "健康"),
            Map.entry("spirituality", "心灵"),
            Map.entry("fashion & beauty", "时尚"),
            Map.entry("science", "科学"),
            Map.entry("history", "历史"),
            Map.entry("film", "影视"),
            Map.entry("colors", "色彩"),
            Map.entry("textures & patterns", "纹理"),
            Map.entry("experimental", "实验"),
            Map.entry("current events", "时事"),
            Map.entry("athletics", "运动"),
            Map.entry("sports", "运动"));

    private UnsplashCategoryMapper() {
    }

    /**
     * 优先使用详情页的第一个主题映射中文分类，其次尝试查询关键词，最后退化为截断关键词。
     *
     * @param topics 详情页展示的主题列表，可为空
     * @param query 管理员提交的搜索关键词
     * @return 不超过 16 个字符的分类，关键词与主题都无法使用时返回 null
     */
    public static String resolve(List<String> topics, String query) {
        if (topics != null) {
            for (String topic : topics) {
                if (topic == null) {
                    continue;
                }
                String mapped = TOPIC_CATEGORIES.get(topic.strip().toLowerCase(Locale.ROOT));
                if (mapped != null) {
                    return mapped;
                }
            }
        }
        String keyword = TextUtils.stripToNull(query);
        if (keyword == null) {
            return null;
        }
        String mapped = TOPIC_CATEGORIES.get(keyword.toLowerCase(Locale.ROOT));
        return mapped != null ? mapped : TextUtils.truncateByCodePoints(keyword, ImageConstant.CATEGORY_MAX_LENGTH);
    }
}
