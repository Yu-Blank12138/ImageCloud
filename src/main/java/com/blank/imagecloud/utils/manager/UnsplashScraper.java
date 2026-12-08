package com.blank.imagecloud.utils.manager;

import com.blank.imagecloud.common.ThrowUtils;
import com.blank.imagecloud.config.properties.UnsplashImportProperties;
import com.blank.imagecloud.exception.ErrorCode;
import com.blank.imagecloud.models.dto.other.importer.UnsplashImageCandidate;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.WaitUntilState;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * 通过无头 Chromium 抓取 Unsplash 搜索页与详情页。
 * 站点对普通 HTTP 请求启用 Anubis 校验，站内 JSON 接口同样不可用，
 * 因此列表与详情统一从浏览器渲染后的 DOM 中解析，图片再由后端直连 CDN 下载。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UnsplashScraper {

    /** 搜索结果卡片的容器，图片与详情链接都位于其中。 */
    private static final String CARD_SELECTOR = "[data-testid=\"asset-grid-masonry-figure\"]";

    /** 免费图片所在图床，付费的 Unsplash+ 图片位于 plus.unsplash.com。 */
    private static final String FREE_IMAGE_HOST = "images.unsplash.com";

    /** 固定使用桌面浏览器标识，避免触发站点对自动化客户端的额外校验。 */
    private static final String USER_AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    /** 读取搜索结果卡片的脚本，按详情链接去重并过滤空字段。 */
    private static final String READ_CARDS_SCRIPT = """
            () => {
              const seen = new Set();
              return [...document.querySelectorAll('[data-testid="asset-grid-masonry-figure"]')]
                .map(figure => {
                  const img = figure.querySelector('img[data-testid="asset-grid-masonry-img"]');
                  const link = figure.querySelector('a[href^="/photos/"]');
                  return {
                    href: link ? link.getAttribute('href') : null,
                    alt: img ? (img.alt || '') : '',
                    src: img ? (img.currentSrc || img.src || '') : ''
                  };
                })
                .filter(item => item.href && item.src && !seen.has(item.href) && seen.add(item.href));
            }
            """;

    /** 点击「Load more」按钮的脚本，按钮不存在时返回 false。 */
    private static final String CLICK_LOAD_MORE_SCRIPT = """
            () => {
              const button = [...document.querySelectorAll('button')]
                .find(item => /^load more$/i.test((item.textContent || '').trim()));
              if (!button) return false;
              button.scrollIntoView({ block: 'center' });
              button.click();
              return true;
            }
            """;

    /** 在页面内请求详情页并解析作者、主题与标签，避免额外导航。 */
    private static final String READ_DETAIL_SCRIPT = """
            async (href) => {
              const response = await fetch(href, { credentials: 'include' });
              const html = await response.text();
              const doc = new DOMParser().parseFromString(html, 'text/html');
              let author = null;
              for (const script of doc.querySelectorAll('script[type="application/ld+json"]')) {
                try {
                  const parsed = JSON.parse(script.textContent || '{}');
                  const item = Array.isArray(parsed) ? parsed[0] : parsed;
                  if (!item || item['@type'] !== 'ImageObject') continue;
                  author = (item.creator && item.creator.name) || (item.author && item.author.name) || null;
                  break;
                } catch (ignored) {
                  // 单条 JSON-LD 解析失败时继续尝试其他脚本块。
                }
              }
              const ogTitle = doc.querySelector('meta[property="og:title"]')?.content || '';
              if (!author && ogTitle.startsWith('Photo by ')) {
                const end = ogTitle.indexOf(' on Unsplash');
                author = end > 9 ? ogTitle.slice(9, end) : null;
              }
              const unique = values => [...new Set(values.filter(value => value))];
              return {
                status: response.status,
                author: author,
                topics: unique([...doc.querySelectorAll('a[href^="/t/"]')]
                  .map(link => (link.textContent || '').trim())),
                tags: unique([...doc.querySelectorAll('a[href*="/s/photos/"]')]
                  .map(link => (link.textContent || '').trim()))
              };
            }
            """;

    private final UnsplashImportProperties properties;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    /**
     * 打开 Unsplash 搜索页，加载足够数量的免费图片并逐条补全详情。
     *
     * @param query 搜索关键词
     * @param limit 期望抓取的图片数量上限
     * @param skip 需要跳过的免费候选数量，用于按主题续爬
     * @param onDetailProgress 详情补全进度回调，参数为已补全数量和总数，可为 null
     * @return 已补全作者、主题和标签的候选图片列表，可能少于期望数量
     */
    public List<UnsplashImageCandidate> scrape(String query, int limit, int skip,
                                               BiConsumer<Integer, Integer> onDetailProgress) {
        ThrowUtils.throwIf(!StringUtils.hasText(query), ErrorCode.VALIDATION_FAILED, "查询关键词不能为空");
        ThrowUtils.throwIf(limit <= 0, ErrorCode.VALIDATION_FAILED, "导入数量必须大于零");
        ThrowUtils.throwIf(skip < 0, ErrorCode.VALIDATION_FAILED, "续爬偏移量不能为负数");
        String searchUrl = "https://unsplash.com/s/photos/" + encodeSegment(query);
        try (Playwright playwright = Playwright.create()) {
            BrowserType.LaunchOptions launchOptions = new BrowserType.LaunchOptions()
                    .setHeadless(properties.isHeadless())
                    .setArgs(List.of("--no-first-run", "--no-default-browser-check",
                            "--disable-blink-features=AutomationControlled"));
            // 站点对 Playwright 自带的无头 Chromium 会下发高难度校验，默认改用系统 Chrome。
            if (StringUtils.hasText(properties.getBrowserChannel())) {
                launchOptions.setChannel(properties.getBrowserChannel().strip());
            }
            Browser browser = playwright.chromium().launch(launchOptions);
            try {
                BrowserContext context = browser.newContext(new Browser.NewContextOptions()
                        .setUserAgent(USER_AGENT)
                        .setLocale("en-US")
                        .setViewportSize(1440, 900));
                context.setDefaultTimeout(30_000);
                Page page = context.newPage();
                page.setDefaultNavigationTimeout(60_000);
                page.navigate(searchUrl, new Page.NavigateOptions()
                        .setWaitUntil(WaitUntilState.DOMCONTENTLOADED)
                        .setTimeout(60_000));
                waitForCards(page);
                expandCards(page, limit, skip);
                List<UnsplashImageCandidate> candidates = readCards(page, limit, skip);
                log.info("Unsplash search collected: query={}, requested={}, skip={}, collected={}",
                        query, limit, skip, candidates.size());
                int total = candidates.size();
                for (int index = 0; index < total; index++) {
                    enrich(page, candidates.get(index));
                    if (onDetailProgress != null) {
                        onDetailProgress.accept(index + 1, total);
                    }
                }
                return candidates;
            } finally {
                browser.close();
            }
        } catch (PlaywrightException exception) {
            log.error("Unsplash scraping failed: query={}", query, exception);
            ThrowUtils.throwException(ErrorCode.SERVICE_UNAVAILABLE,
                    "Unsplash 抓取失败，请确认本机已安装 Google Chrome 后重试");
            return List.of();
        }
    }

    /**
     * 下载指定图片的高清版本，仅允许访问 Unsplash 免费图床并限制单张大小。
     *
     * @param imageUrl 搜索页卡片上的图片地址
     * @return 图片字节内容
     * @throws IOException 下载失败或超过大小限制时抛出
     */
    public byte[] downloadImage(String imageUrl) throws IOException {
        URI uri;
        try {
            uri = URI.create(largeImageUrl(imageUrl));
        } catch (IllegalArgumentException exception) {
            throw new IOException("Invalid image url", exception);
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || !FREE_IMAGE_HOST.equalsIgnoreCase(uri.getHost())) {
            throw new IOException("Image host is not allowed");
        }
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(40))
                .header("User-Agent", USER_AGENT)
                .header("Accept", "image/*")
                .GET()
                .build();
        HttpResponse<InputStream> response = null;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IOException("Image download interrupted", exception);
        }
        if (response.statusCode() != 200) {
            throw new IOException("Image download failed with status " + response.statusCode());
        }
        long maxBytes = properties.getMaxDownloadBytes();
        try (InputStream input = response.body(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            long total = 0;
            int read;
            while ((read = input.read(buffer)) != -1) {
                total += read;
                if (total > maxBytes) {
                    throw new IOException("Image exceeds size limit");
                }
                output.write(buffer, 0, read);
            }
            return output.toByteArray();
        }
    }

    /**
     * 等待搜索页渲染出至少一张图片卡片。
     *
     * @param page 已打开搜索页的浏览器页面
     */
    private void waitForCards(Page page) {
        for (int attempt = 0; attempt < 15; attempt++) {
            if (countCards(page) > 0) {
                return;
            }
            page.waitForTimeout(1000);
        }
        ThrowUtils.throwException(ErrorCode.SERVICE_UNAVAILABLE, "Unsplash 搜索页未加载出图片，请稍后重试");
    }

    /**
     * 通过点击「Load more」和真实滚轮事件持续加载卡片，直到达到期望数量或连续两轮无增长。
     *
     * <p>搜索页首批只渲染约 20 张卡片：必须先点击一次「Load more」才会开启后续的无限滚动，
     * 之后依赖鼠标滚轮事件触发懒加载；仅用 window.scrollTo 不会触发新批次。</p>
     *
     * @param page 已打开搜索页的浏览器页面
     * @param limit 期望的免费图片数量上限
     * @param skip 需要跳过的免费候选数量
     */
    private void expandCards(Page page, int limit, int skip) {
        // 卡片中约四分之一是付费图，需要多加载一些基数才能覆盖跳过区间并凑够目标数量。
        int target = (skip + limit) * 4 / 3 + 1;
        int stagnantRounds = 0;
        for (int round = 0; round < 20; round++) {
            int before = countCards(page);
            if (before >= target) {
                return;
            }
            boolean clicked = Boolean.TRUE.equals(page.evaluate(CLICK_LOAD_MORE_SCRIPT));
            // 点击后新批次需要网络请求时间；首轮点击后按钮消失，改由滚轮事件驱动无限滚动。
            int wheels = clicked ? 1 : 3;
            for (int index = 0; index < wheels; index++) {
                page.mouse().wheel(0, 1600);
                page.waitForTimeout(clicked ? 2000 : 1200);
            }
            int after = countCards(page);
            stagnantRounds = after <= before ? stagnantRounds + 1 : 0;
            if (stagnantRounds >= 2) {
                log.info("Unsplash cards stopped growing: cards={}, target={}, skip={}", after, target, skip);
                return;
            }
        }
    }

    /**
     * 读取当前页面上的免费图片卡片并按详情路径去重。
     *
     * @param page 已打开搜索页的浏览器页面
     * @param limit 最多返回的卡片数量
     * @param skip 需要跳过的免费候选数量
     * @return 未做详情补全的候选列表
     */
    private List<UnsplashImageCandidate> readCards(Page page, int limit, int skip) {
        Object raw = page.evaluate(READ_CARDS_SCRIPT);
        List<UnsplashImageCandidate> candidates = new ArrayList<>();
        if (!(raw instanceof List<?> rows)) {
            return candidates;
        }
        int freeIndex = 0;
        for (Object row : rows) {
            if (!(row instanceof Map<?, ?> item)) {
                continue;
            }
            String href = asString(item.get("href"));
            String source = asString(item.get("src"));
            // 付费图片直接跳过，避免导入后无法公开访问。
            if (!StringUtils.hasText(href) || !source.startsWith("https://" + FREE_IMAGE_HOST + "/")) {
                continue;
            }
            // 续爬时跳过上次已经扫描过的免费候选，只补全真正的新图片。
            if (freeIndex++ < skip) {
                continue;
            }
            UnsplashImageCandidate candidate = new UnsplashImageCandidate();
            candidate.setDetailPath(href);
            candidate.setSourceUrl("https://unsplash.com" + href);
            candidate.setImageUrl(source);
            candidate.setAltText(asString(item.get("alt")));
            candidates.add(candidate);
            if (candidates.size() >= limit) {
                break;
            }
        }
        return candidates;
    }

    /**
     * 在页面内请求详情页，补全作者、主题与标签；失败时保留卡片已有信息。
     *
     * @param page 已打开搜索页的浏览器页面
     * @param candidate 待补全的候选图片
     */
    private void enrich(Page page, UnsplashImageCandidate candidate) {
        Object raw;
        try {
            raw = page.evaluate(READ_DETAIL_SCRIPT, candidate.getDetailPath());
        } catch (PlaywrightException exception) {
            log.warn("Unsplash detail failed: path={}", candidate.getDetailPath());
            return;
        }
        if (!(raw instanceof Map<?, ?> detail)) {
            return;
        }
        Object status = detail.get("status");
        if (!(status instanceof Number number) || number.intValue() != 200) {
            log.warn("Unsplash detail status unexpected: path={}, status={}",
                    candidate.getDetailPath(), status);
            return;
        }
        candidate.setAuthor(trimToNull(asString(detail.get("author"))));
        candidate.setTopics(asStringList(detail.get("topics")));
        candidate.setTags(asStringList(detail.get("tags")));
    }

    /**
     * 判断卡片是否为 Unsplash 免费图床图片。
     *
     * @param imageUrl 卡片图片地址
     * @return 属于免费图床时返回 true
     */
    public boolean isFreeImage(String imageUrl) {
        return imageUrl != null
                && imageUrl.toLowerCase(Locale.ROOT).startsWith("https://" + FREE_IMAGE_HOST + "/");
    }

    /**
     * 统计当前页面已渲染的卡片数量。
     *
     * @param page 浏览器页面
     * @return 卡片数量
     */
    private static int countCards(Page page) {
        Object raw = page.evaluate("() => document.querySelectorAll('" + CARD_SELECTOR + "').length");
        return raw instanceof Number number ? number.intValue() : 0;
    }

    /**
     * 把卡片上的小图地址替换为高清 JPEG 参数。
     *
     * @param imageUrl 卡片图片地址
     * @return 高清图片地址
     */
    private static String largeImageUrl(String imageUrl) {
        String result = imageUrl
                .replaceAll("([?&])w=\\d+", "$1w=2400")
                .replaceAll("([?&])q=\\d+", "$1q=85")
                .replace("auto=format", "fm=jpg");
        if (!result.contains("w=")) {
            result = result + (result.contains("?") ? "&" : "?") + "w=2400";
        }
        if (!result.contains("fm=")) {
            result = result + "&fm=jpg";
        }
        return result;
    }

    /**
     * 对搜索关键词做路径编码，避免中文与空格破坏搜索地址。
     *
     * @param query 搜索关键词
     * @return 可用于 URL 路径的编码结果
     */
    private static String encodeSegment(String query) {
        return URLEncoder.encode(query.strip(), StandardCharsets.UTF_8).replace("+", "%20");
    }

    /**
     * 把脚本返回的任意值转换为字符串。
     *
     * @param value 脚本返回值
     * @return 字符串值，未提供时返回空字符串
     */
    private static String asString(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    /**
     * 把脚本返回的数组转换为去空字符串列表。
     *
     * @param value 脚本返回值
     * @return 字符串列表，类型不符时返回空列表
     */
    private static List<String> asStringList(Object value) {
        if (!(value instanceof List<?> items)) {
            return List.of();
        }
        List<String> result = new ArrayList<>(items.size());
        for (Object item : items) {
            String text = asString(item).trim();
            if (!text.isEmpty()) {
                result.add(text);
            }
        }
        return result;
    }

    /**
     * 去除首尾空白，空白字符串转为 null。
     *
     * @param value 原始字符串
     * @return 处理后的字符串或 null
     */
    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.strip() : null;
    }
}
