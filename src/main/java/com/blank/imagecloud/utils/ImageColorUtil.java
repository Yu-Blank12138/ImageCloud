package com.blank.imagecloud.utils;

/**
 * 图片主色调解析与色相匹配工具。
 *
 * <p>主色调来自数据万象的 imageAve 能力，格式为 0xRRGGBB。本工具只做颜色空间的算术转换，
 * 不读取图片像素，因此计算开销与图片尺寸无关。</p>
 */
public final class ImageColorUtil {

    /** 判定为中性色的饱和度上限，低于该值的颜色不具备稳定色相。 */
    private static final double NEUTRAL_SATURATION = 0.10;

    /** 明度高于该值的颜色按白色处理，避免高亮区域色相抖动。 */
    private static final double WHITE_LIGHTNESS = 0.90;

    /** 明度低于该值的颜色按黑色处理，避免暗部色相抖动。 */
    private static final double BLACK_LIGHTNESS = 0.12;

    private ImageColorUtil() {
    }

    /**
     * 解析数据万象返回的主色调。
     *
     * @param ave 形如 0xRRGGBB 的主色调，允许为空
     * @return 0–16777215 的 RGB 整数；为空或格式无效时返回 null
     */
    public static Integer parseAve(String ave) {
        if (ave == null || ave.length() != 8 || !ave.regionMatches(true, 0, "0x", 0, 2)) {
            return null;
        }
        return parseHex(ave.substring(2));
    }

    /**
     * 解析查询颜色，格式已由请求参数校验保证为 #RRGGBB。
     *
     * @param color 形如 #RRGGBB 的颜色
     * @return 0–16777215 的 RGB 整数
     */
    public static int parseHexColor(String color) {
        return Integer.parseInt(color.substring(1), 16);
    }

    /**
     * 计算图片主色与查询色的匹配距离，中性色与彩色分别处理。
     *
     * <p>中性色只与同类中性色匹配；彩色之间按色相圆环距离比较，超过阈值视为不匹配。</p>
     *
     * @param imageRgb 图片主色调
     * @param queryRgb 查询颜色
     * @param hueThreshold 允许的最大色相角度差，单位度
     * @return 匹配距离，数值越小越接近；不匹配时返回 null
     */
    public static Double matchDistance(int imageRgb, int queryRgb, double hueThreshold) {
        Hsl image = toHsl(imageRgb);
        Hsl query = toHsl(queryRgb);
        NeutralTone queryTone = neutralTone(query);
        NeutralTone imageTone = neutralTone(image);
        if (queryTone != null) {
            return queryTone == imageTone ? 0D : null;
        }
        if (imageTone != null) {
            return null;
        }
        double distance = hueDistance(image.hue(), query.hue());
        return distance <= hueThreshold ? distance : null;
    }

    /**
     * 解析 6 位十六进制颜色。
     *
     * @param hex 不含前缀的六位十六进制字符串
     * @return RGB 整数；格式无效时返回 null
     */
    private static Integer parseHex(String hex) {
        if (hex.length() != 6) {
            return null;
        }
        try {
            return Integer.parseInt(hex, 16);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 将 RGB 转换为 HSL，色相单位为度。
     *
     * @param rgb 0–16777215 的 RGB 整数
     * @return HSL 分量
     */
    private static Hsl toHsl(int rgb) {
        double red = ((rgb >> 16) & 0xFF) / 255D;
        double green = ((rgb >> 8) & 0xFF) / 255D;
        double blue = (rgb & 0xFF) / 255D;
        double max = Math.max(red, Math.max(green, blue));
        double min = Math.min(red, Math.min(green, blue));
        double lightness = (max + min) / 2D;
        double delta = max - min;
        if (delta == 0D) {
            return new Hsl(0D, 0D, lightness);
        }
        double saturation = lightness > 0.5D ? delta / (2D - max - min) : delta / (max + min);
        double hue;
        if (max == red) {
            hue = (green - blue) / delta + (green < blue ? 6D : 0D);
        } else if (max == green) {
            hue = (blue - red) / delta + 2D;
        } else {
            hue = (red - green) / delta + 4D;
        }
        return new Hsl(hue * 60D, saturation, lightness);
    }

    /**
     * 计算两个色相之间的圆环距离。
     *
     * @param first 第一个色相，单位度
     * @param second 第二个色相，单位度
     * @return 0–180 的最小角度差
     */
    private static double hueDistance(double first, double second) {
        double difference = Math.abs(first - second) % 360D;
        return difference > 180D ? 360D - difference : difference;
    }

    /**
     * 判断颜色属于哪类中性色。
     *
     * @param hsl HSL 分量
     * @return 中性色分类；具备稳定色相时返回 null
     */
    private static NeutralTone neutralTone(Hsl hsl) {
        if (hsl.lightness() <= BLACK_LIGHTNESS) {
            return NeutralTone.BLACK;
        }
        if (hsl.lightness() >= WHITE_LIGHTNESS) {
            return NeutralTone.WHITE;
        }
        return hsl.saturation() < NEUTRAL_SATURATION ? NeutralTone.GRAY : null;
    }

    /** HSL 颜色分量，色相单位为度，饱和度与明度取 0–1。 */
    private record Hsl(double hue, double saturation, double lightness) {
    }

    /** 中性色分类，用于黑白灰之间的互斥匹配。 */
    private enum NeutralTone {
        BLACK, GRAY, WHITE
    }
}
