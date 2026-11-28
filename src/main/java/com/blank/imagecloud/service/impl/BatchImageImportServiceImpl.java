package com.blank.imagecloud.service.impl;

import com.blank.imagecloud.common.ThrowUtils;
import com.blank.imagecloud.config.properties.UnsplashImportProperties;
import com.blank.imagecloud.constant.ImageConstant;
import com.blank.imagecloud.exception.ErrorCode;
import com.blank.imagecloud.mapper.ImageImportCursorMapper;
import com.blank.imagecloud.models.dto.image.AdminImageImportRequest;
import com.blank.imagecloud.models.dto.other.ImageImportItem;
import com.blank.imagecloud.models.dto.other.UnsplashImageCandidate;
import com.blank.imagecloud.models.vo.image.ImageUploadVo;
import com.blank.imagecloud.models.vo.others.ImportFailureVo;
import com.blank.imagecloud.models.vo.others.ImportProgressVo;
import com.blank.imagecloud.service.BatchImageImportService;
import com.blank.imagecloud.service.ImageService;
import com.blank.imagecloud.utils.InMemoryMultipartFile;
import com.blank.imagecloud.utils.TextUtils;
import com.blank.imagecloud.utils.manager.CosManager;
import com.blank.imagecloud.utils.manager.UnsplashCategoryMapper;
import com.blank.imagecloud.utils.manager.UnsplashScraper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 编排 Unsplash 抓取、图片下载、对象存储转存与入库，并通过 SSE 推送整体进度。
 * 单张图片失败只记录原因，不中断批次；抓取与下载阶段均检查连接是否仍然有效。
 */
@Slf4j
@Service
public class BatchImageImportServiceImpl implements BatchImageImportService {

    /** 同一管理员同时只允许一个导入任务，避免重复抓取和配额浪费。 */
    private final Map<Long, Boolean> runningTasks = new ConcurrentHashMap<>();

    /** 失败明细最多返回的条数，避免结束事件过大。 */
    private static final int MAX_FAILURE_ENTRIES = 20;

    /** 单张图片最多保留的标签数量。 */
    private static final int MAX_TAG_COUNT = 12;

    private final UnsplashScraper unsplashScraper;
    private final UnsplashImportProperties properties;
    private final CosManager cosManager;
    private final ImageService imageService;
    private final ImageImportCursorMapper imageImportCursorMapper;
    private final TaskExecutor taskExecutor;

    /**
     * 注入抓取器、配置、存储、图片服务与导入游标访问器，并显式指定 Spring Boot 自动配置的任务执行器。
     * 容器中同时存在 taskScheduler，必须用 @Qualifier 消除歧义。
     *
     * @param unsplashScraper Unsplash 抓取器
     * @param properties 批量导入配置
     * @param cosManager 图片上传与对象存储业务类
     * @param imageService 图片服务
     * @param imageImportCursorMapper 导入主题游标的数据访问接口
     * @param taskExecutor 用于异步执行导入任务的应用线程池
     */
    public BatchImageImportServiceImpl(UnsplashScraper unsplashScraper,
                                       UnsplashImportProperties properties,
                                       CosManager cosManager,
                                       ImageService imageService,
                                       ImageImportCursorMapper imageImportCursorMapper,
                                       @Qualifier("applicationTaskExecutor") TaskExecutor taskExecutor) {
        this.unsplashScraper = unsplashScraper;
        this.properties = properties;
        this.cosManager = cosManager;
        this.imageService = imageService;
        this.imageImportCursorMapper = imageImportCursorMapper;
        this.taskExecutor = taskExecutor;
    }

    /**
     * 启动批量导入任务并返回 SSE 连接，任务在线程池中异步执行。
     *
     * @param operatorId 已通过管理员鉴权的当前用户 ID
     * @param request 搜索关键词与本次导入数量
     * @return 推送进度和结束事件的 SSE 连接
     */
    @Override
    public SseEmitter importFromUnsplash(Long operatorId, AdminImageImportRequest request) {
        ThrowUtils.throwIf(operatorId == null || operatorId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(request == null, ErrorCode.VALIDATION_FAILED);
        String query = TextUtils.stripToNull(request.getQuery());
        ThrowUtils.throwIf(query == null, ErrorCode.VALIDATION_FAILED, "请输入查询关键词");
        int count = request.getCount() == null ? properties.getMaxCount() : request.getCount();
        ThrowUtils.throwIf(count < 1 || count > properties.getMaxCount(), ErrorCode.VALIDATION_FAILED,
                "单次最多导入 " + properties.getMaxCount() + " 张图片");
        ThrowUtils.throwIf(runningTasks.putIfAbsent(operatorId, Boolean.TRUE) != null,
                ErrorCode.CONFLICT, "已有批量导入任务正在进行，请等待完成");

        SseEmitter emitter = new SseEmitter(properties.getTaskTimeout().toMillis());
        AtomicBoolean cancelled = new AtomicBoolean(false);
        emitter.onCompletion(() -> cancelled.set(true));
        emitter.onTimeout(() -> cancelled.set(true));
        emitter.onError(throwable -> cancelled.set(true));
        taskExecutor.execute(() -> {
            try {
                runImport(operatorId, query, count, emitter, cancelled);
            } catch (Exception exception) {
                log.error("Batch image import failed: operatorId={}, query={}", operatorId, query, exception);
                send(emitter, cancelled, "error",
                        progress("DONE", 100, 0, 0, 0, 0,
                                "导入任务异常结束，请稍后重试", null));
            } finally {
                runningTasks.remove(operatorId);
            }
        });
        return emitter;
    }

    /**
     * 执行抓取与逐张入库，并在每个阶段结束或每张处理完成后推送进度。
     *
     * @param operatorId 执行导入的管理员 ID
     * @param query 搜索关键词
     * @param count 期望导入数量
     * @param emitter SSE 连接
     * @param cancelled 连接是否已关闭的标记
     */
    private void runImport(Long operatorId, String query, int count, SseEmitter emitter, AtomicBoolean cancelled) {
        log.info("Batch image import started: operatorId={}, query={}, count={}", operatorId, query, count);
        // 读取该主题的历史游标，从上次抓取位置之后继续，避免每次重复扫描同一批图片。
        Integer storedOffset = imageImportCursorMapper.selectImportOffset(query);
        int skip = storedOffset == null ? 0 : storedOffset;
        send(emitter, cancelled, "progress",
                progress("SEARCH", 2, 0, 0, 0, 0,
                        skip > 0 ? "正在从第 " + skip + " 张之后继续抓取" : "正在打开 Unsplash 搜索页", null));

        // 抓取阶段占进度条前 30%，详情补全按已处理数量递增。
        List<UnsplashImageCandidate> candidates = unsplashScraper.scrape(query, count, skip, (done, total) -> {
            int percent = total <= 0 ? 5 : 5 + (int) Math.round(25.0 * done / total);
            send(emitter, cancelled, "progress",
                    progress("DETAIL", percent, done, total, 0, 0, "正在读取图片作者与标签", null));
        });
        if (cancelled.get()) {
            return;
        }
        if (candidates.isEmpty()) {
            log.info("Batch image import reached the end: operatorId={}, query={}, skip={}", operatorId, query, skip);
            send(emitter, cancelled, "done",
                    progress("DONE", 100, 0, 0, 0, 0, "该主题已抓完，没有新的图片", List.of()));
            complete(emitter);
            return;
        }
        // 游标按本次实际扫描的候选数量单调前进，失败或重复的条目也计入，保证下次不会原地重扫。
        int nextOffset = skip + candidates.size();

        Set<String> imported = imageService.findImportedSourceUrls(
                candidates.stream().map(UnsplashImageCandidate::getSourceUrl).toList());
        List<UnsplashImageCandidate> pending = candidates.stream()
                .filter(candidate -> !imported.contains(candidate.getSourceUrl()))
                .toList();
        int skipped = candidates.size() - pending.size();
        int total = pending.size();
        if (total == 0) {
            saveImportOffset(query, nextOffset);
            log.info("Batch image import found nothing new: operatorId={}, query={}, skipped={}, nextOffset={}",
                    operatorId, query, skipped, nextOffset);
            send(emitter, cancelled, "done",
                    progress("DONE", 100, 0, 0, 0, 0, "没有新的图片，候选图片均已导入", List.of()));
            complete(emitter);
            return;
        }

        int succeeded = 0;
        int failed = 0;
        List<ImportFailureVo> failures = new ArrayList<>();
        for (int index = 0; index < total; index++) {
            if (cancelled.get()) {
                log.info("Batch image import cancelled: operatorId={}, processed={}", operatorId, index);
                return;
            }
            UnsplashImageCandidate candidate = pending.get(index);
            String name = buildName(candidate, query, index);
            try {
                byte[] bytes = unsplashScraper.downloadImage(candidate.getImageUrl());
                InMemoryMultipartFile file = new InMemoryMultipartFile(
                        "file", buildFilename(candidate), "image/jpeg", bytes);
                ImageUploadVo uploaded = cosManager.uploadImage(file, ImageConstant.DEFAULT_STORAGE_PREFIX);
                imageService.createByImport(operatorId, buildItem(candidate, uploaded, name));
                succeeded++;
            } catch (Exception exception) {
                failed++;
                log.warn("Batch image import skipped one image: operatorId={}, sourceUrl={}, reason={}",
                        operatorId, candidate.getSourceUrl(), exception.getMessage());
                if (failures.size() < MAX_FAILURE_ENTRIES) {
                    failures.add(failure(index + 1, name, describeFailure(exception)));
                }
            }
            int percent = 30 + (int) Math.round(70.0 * (index + 1) / total);
            // 导入阶段的失败同样计入已处理数量，保证进度单调递增。
            send(emitter, cancelled, "progress",
                    progress("IMPORT", percent, index + 1, total, succeeded, failed,
                            "已导入 " + succeeded + " 张，失败 " + failed + " 张", null));
        }

        saveImportOffset(query, nextOffset);
        log.info("Batch image import finished: operatorId={}, query={}, succeeded={}, failed={}, skipped={}, nextOffset={}",
                operatorId, query, succeeded, failed, skipped, nextOffset);
        String message = "导入完成，成功 " + succeeded + " 张，失败 " + failed + " 张"
                + (skipped > 0 ? "，跳过已重复 " + skipped + " 张" : "")
                + (skip > 0 ? "，本次从第 " + skip + " 张之后继续" : "");
        send(emitter, cancelled, "done",
                progress("DONE", 100, total, total, succeeded, failed, message, failures));
        complete(emitter);
    }

    /**
     * 保存主题候选偏移量，记录本次导入后下次应跳过的位置。
     *
     * @param query 搜索关键词
     * @param nextOffset 下次抓取时需要跳过的免费候选数量
     */
    private void saveImportOffset(String query, int nextOffset) {
        imageImportCursorMapper.upsertImportOffset(query, nextOffset);
        log.info("Import cursor saved: query={}, nextOffset={}", query, nextOffset);
    }

    /**
     * 组装入库数据，作者信息拼接在说明中，分类由详情页主题映射而来。
     *
     * @param candidate 已补全的候选图片
     * @param uploaded 对象存储返回的图片信息
     * @param name 已截断的图片名称
     * @return 可直接入库的图片数据
     */
    private ImageImportItem buildItem(UnsplashImageCandidate candidate, ImageUploadVo uploaded, String name) {
        ImageImportItem item = new ImageImportItem();
        item.setName(name);
        item.setDescription(buildDescription(candidate));
        item.setCategories(UnsplashCategoryMapper.resolveAll(candidate.getTopics()));
        item.setTags(normalizeTags(candidate.getTags()));
        item.setSourceUrl(candidate.getSourceUrl());
        item.setOriginalObjectKey(uploaded.getOriginalObjectKey());
        item.setThumbnailObjectKey(uploaded.getThumbnailObjectKey());
        item.setOriginalFilename(uploaded.getOriginalFilename());
        item.setFormat(uploaded.getFormat());
        item.setFileSize(uploaded.getFileSize());
        item.setWidth(uploaded.getWidth());
        item.setHeight(uploaded.getHeight());
        return item;
    }

    /**
     * 生成图片名称：优先使用 alt 描述并将首字母大写，超长时回退到词边界截断；
     * 缺少 alt 时使用关键词加序号。
     *
     * @param candidate 候选图片
     * @param query 搜索关键词
     * @param index 候选序号，从 0 开始
     * @return 不超过名称上限的可读标题
     */
    private static String buildName(UnsplashImageCandidate candidate, String query, int index) {
        String alt = TextUtils.stripToNull(candidate.getAltText());
        if (alt == null) {
            return TextUtils.truncateByCodePoints(query + " " + (index + 1), ImageConstant.NAME_MAX_LENGTH);
        }
        String normalized = alt.replaceAll("\\s+", " ").strip();
        int first = normalized.codePointAt(0);
        String title = new StringBuilder()
                .appendCodePoint(Character.toUpperCase(first))
                .append(normalized.substring(Character.charCount(first)))
                .toString();
        return truncateAtWordBoundary(title, ImageConstant.NAME_MAX_LENGTH);
    }

    /**
     * 按码点上限截断，尽量回退到最近的空格，避免把英文单词切成半截。
     *
     * @param value 原始文本
     * @param maxCodePoints 允许保留的最大码点数
     * @return 未超限时原样返回，超限时返回词边界截断并追加省略号的结果
     */
    private static String truncateAtWordBoundary(String value, int maxCodePoints) {
        if (value.codePointCount(0, value.length()) <= maxCodePoints) {
            return value;
        }
        // 预留一个码点给省略号；截断位置落在后半段时回退到最近的空格。
        String cut = TextUtils.truncateByCodePoints(value, maxCodePoints - 1).strip();
        int lastSpace = cut.lastIndexOf(' ');
        if (lastSpace > cut.length() / 2) {
            cut = cut.substring(0, lastSpace).strip();
        }
        return cut + "…";
    }

    /**
     * 拼接图片说明，包含 alt 描述与摄影师署名，超长时截断到字段上限。
     *
     * @param candidate 候选图片
     * @return 不超过说明字段上限的文本
     */
    private static String buildDescription(UnsplashImageCandidate candidate) {
        String alt = TextUtils.stripToNull(candidate.getAltText());
        String author = TextUtils.stripToNull(candidate.getAuthor());
        String description = alt != null ? alt : "Unsplash 图片";
        if (author != null) {
            description = description + " · 作者：" + author;
        }
        return TextUtils.truncateByCodePoints(description, ImageConstant.DESCRIPTION_MAX_LENGTH);
    }

    /**
     * 从详情路径生成原始文件名，固定使用 jpg 后缀与下载参数一致。
     *
     * @param candidate 候选图片
     * @return 用于上传校验与对象命名的文件名
     */
    private static String buildFilename(UnsplashImageCandidate candidate) {
        String path = candidate.getDetailPath();
        String slug = path == null ? "" : path.substring(path.lastIndexOf('/') + 1);
        String base = StringUtils.hasText(slug) ? slug : "unsplash";
        return TextUtils.truncateByCodePoints(base, 200) + ".jpg";
    }

    /**
     * 规整标签：去除空白、截断到单标签上限、去重并限制数量。
     *
     * @param tags 详情页解析出的标签列表
     * @return 可直接写入 JSON 列的标签列表
     */
    private static List<String> normalizeTags(List<String> tags) {
        if (tags == null || tags.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (String tag : tags) {
            String value = TextUtils.stripToNull(tag);
            if (value == null) {
                continue;
            }
            result.add(TextUtils.truncateByCodePoints(value, ImageConstant.TAG_MAX_LENGTH));
            if (result.size() >= MAX_TAG_COUNT) {
                break;
            }
        }
        return List.copyOf(result);
    }

    /**
     * 构造进度事件数据。
     *
     * @param phase 当前阶段
     * @param percent 进度百分比
     * @param processed 已处理数量
     * @param total 总数
     * @param succeeded 成功数量
     * @param failed 失败数量
     * @param message 展示文案
     * @param failures 失败明细，仅结束事件使用
     * @return 进度事件数据
     */
    private static ImportProgressVo progress(String phase, int percent, int processed, int total,
                                             int succeeded, int failed, String message,
                                             List<ImportFailureVo> failures) {
        ImportProgressVo vo = new ImportProgressVo();
        vo.setPhase(phase);
        vo.setPercent(Math.min(100, Math.max(0, percent)));
        vo.setProcessed(processed);
        vo.setTotal(total);
        vo.setSucceeded(succeeded);
        vo.setFailed(failed);
        vo.setMessage(message);
        vo.setFailures(failures);
        return vo;
    }

    /**
     * 构造单条失败明细。
     *
     * @param index 候选序号，从 1 开始
     * @param name 图片名称
     * @param reason 失败原因
     * @return 失败明细
     */
    private static ImportFailureVo failure(int index, String name, String reason) {
        ImportFailureVo vo = new ImportFailureVo();
        vo.setIndex(index);
        vo.setName(name);
        vo.setReason(reason);
        return vo;
    }

    /**
     * 把异常转换为可展示的失败原因，避免把堆栈或内部细节返回给前端。
     *
     * @param exception 单张图片处理时的异常
     * @return 简短失败原因
     */
    private static String describeFailure(Exception exception) {
        if (exception instanceof IOException) {
            return "图片下载失败或超过 20MB 限制";
        }
        String message = exception.getMessage();
        return StringUtils.hasText(message) ? message : "图片处理失败";
    }

    /**
     * 推送一条 SSE 事件，连接已关闭时标记取消并停止后续处理。
     *
     * @param emitter SSE 连接
     * @param cancelled 连接是否已关闭的标记
     * @param event 事件名称
     * @param data 事件数据
     */
    private static void send(SseEmitter emitter, AtomicBoolean cancelled, String event, ImportProgressVo data) {
        if (cancelled.get()) {
            return;
        }
        try {
            emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException exception) {
            log.info("Batch image import stream closed: event={}, reason={}", event, exception.getMessage());
            cancelled.set(true);
        }
    }

    /**
     * 关闭 SSE 连接，异常表示客户端已经断开，无需额外处理。
     *
     * @param emitter SSE 连接
     */
    private static void complete(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (IllegalStateException ignored) {
            // 连接已经结束时忽略完成调用。
        }
    }
}
