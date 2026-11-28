package com.blank.imagecloud.utils.manager;

import com.blank.imagecloud.constant.ImageConstant;
import com.blank.imagecloud.utils.TextUtils;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 将 Unsplash 的英文主题映射为 {@code ImageConstant.GALLERY_CATEGORIES} 闭集内的中文分类。
 * 覆盖 https://unsplash.com/t 的官方主题以及导入时会出现的同义主题，一张图片可映射出多个分类；
 * 没有任何主题命中闭集时回退「其它」，保证写入 image.categories 的值始终合法。
 */
public final class UnsplashCategoryMapper {

    /**
     * Unsplash 主题标题到中文分类的映射，键统一为小写。
     * 页面导航展示的简称（Architecture、Textures）与详情页使用的全称（Architecture &amp; Interiors、
     * Textures &amp; Patterns）都写入同一条映射，避免因展示文案不同而漏翻。
     */
    private static final Map<String, String> TOPIC_CATEGORIES = Map.ofEntries(
            Map.entry("wallpapers", "壁纸"),
            Map.entry("wallpaper", "壁纸"),
            Map.entry("nature", "自然"),
            Map.entry("people", "人物"),
            Map.entry("street photography", "人物"),
            Map.entry("fashion & beauty", "人物"),
            Map.entry("arts & culture", "人物"),
            Map.entry("animals", "动物"),
            Map.entry("architecture", "建筑与室内"),
            Map.entry("architecture & interiors", "建筑与室内"),
            Map.entry("interiors", "建筑与室内"),
            Map.entry("places", "建筑与室内"),
            Map.entry("travel", "旅行"),
            Map.entry("food & drink", "美食饮品"),
            Map.entry("technology", "科技"),
            Map.entry("science", "科技"),
            Map.entry("textures", "纹理"),
            Map.entry("textures & patterns", "纹理"),
            Map.entry("colors", "纹理"),
            Map.entry("business & work", "商业与办公"),
            Map.entry("health & wellness", "健康与养生"),
            Map.entry("film", "胶片"),
            Map.entry("experimental", "实验"),
            Map.entry("3d renders", "实验"),
            Map.entry("3d-renders", "实验"),
            Map.entry("sports", "实验"),
            Map.entry("athletics", "实验"),
            Map.entry("current events", "时事"),
            Map.entry("history", "时事"),
            Map.entry("spirituality", "心灵"));

    private UnsplashCategoryMapper() {
    }

    /**
     * 按详情页主题顺序映射为中文分类，去重后最多保留 5 个。
     * 没有主题、或所有主题都未命中闭集时返回只含「其它」的列表。
     *
     * @param topics 详情页展示的主题列表，可为空
     * @return 闭集内的中文分类列表，保证至少包含一个元素
     */
    public static List<String> resolveAll(List<String> topics) {
        Set<String> categories = new LinkedHashSet<>();
        if (topics != null) {
            for (String topic : topics) {
                String title = TextUtils.stripToNull(topic);
                if (title == null) {
                    continue;
                }
                String mapped = TOPIC_CATEGORIES.get(title.toLowerCase(Locale.ROOT));
                if (mapped == null) {
                    continue;
                }
                categories.add(mapped);
                if (categories.size() >= ImageConstant.CATEGORY_MAX_COUNT) {
                    break;
                }
            }
        }
        // 没有任何主题命中闭集时归入「其它」，避免写入空分类。
        return categories.isEmpty() ? List.of(ImageConstant.CATEGORY_OTHER) : List.copyOf(categories);
    }
}
