package com.blank.imagecloud.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.blank.imagecloud.common.ThrowUtils;
import com.blank.imagecloud.config.AiEditProperties;
import com.blank.imagecloud.config.AiTaskQueueConfig;
import com.blank.imagecloud.constant.AiEditConstant;
import com.blank.imagecloud.constant.AiEditFeature;
import com.blank.imagecloud.constant.AiEditProvider;
import com.blank.imagecloud.constant.AiEditTaskStatus;
import com.blank.imagecloud.constant.UserConstant;
import com.blank.imagecloud.exception.BusinessException;
import com.blank.imagecloud.exception.ErrorCode;
import com.blank.imagecloud.mapper.AiEditQuotaMapper;
import com.blank.imagecloud.mapper.AiEditTaskMapper;
import com.blank.imagecloud.models.dto.other.ai.AiEditPollResult;
import com.blank.imagecloud.models.dto.ai.AiEditRequest;
import com.blank.imagecloud.models.dto.other.ai.AiEditSubmitResult;
import com.blank.imagecloud.models.dto.other.ai.AiImageEditCommand;
import com.blank.imagecloud.models.entity.AiEditTask;
import com.blank.imagecloud.models.entity.UserAccount;
import com.blank.imagecloud.models.vo.ai.AiEditFeatureCostVo;
import com.blank.imagecloud.models.vo.ai.AiEditQuotaVo;
import com.blank.imagecloud.models.vo.ai.AiEditTaskVo;
import com.blank.imagecloud.service.AiEditService;
import com.blank.imagecloud.service.UserService;
import com.blank.imagecloud.utils.CosUtil;
import com.blank.imagecloud.utils.TextUtils;
import com.blank.imagecloud.utils.manager.ai.AiImageEditProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * AI 改图任务编排。
 * 负责额度校验、临时对象上传、厂商调用与轮询、结果转存和状态流转，图片不进入图片主表。
 */
@Slf4j
@Service
public class AiEditServiceImpl implements AiEditService {

    /** 输入图与涂抹图允许的扩展名。 */
    private static final Set<String> IMAGE_EXTENSIONS = Set.of(
            "jpg", "jpeg", "png", "webp", "bmp", "tif", "tiff");

    /** 结果图需要按 JPEG 输出的输入扩展名。 */
    private static final Set<String> JPEG_EXTENSIONS = Set.of("jpg", "jpeg");

    /** 单张图片大小上限，与项目上传限制保持一致。 */
    private static final long MAX_UPLOAD_SIZE = 10L * 1024 * 1024;

    /** 额度账期格式，按月统计。 */
    private static final DateTimeFormatter PERIOD_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM");

    /** 单次调度最多启动的排队任务数，避免一轮占用过久。 */
    private static final int DISPATCH_BATCH_SIZE = 5;

    /** 单次调度最多轮询的进行中任务数。 */
    private static final int POLL_BATCH_SIZE = 20;

    /** 扩图比例的默认值。 */
    private static final double DEFAULT_EXPAND_SCALE = 1.25;

    /** 轮询进行中任务的分布式锁键，保证多实例下只有一个实例调用厂商。 */
    private static final String POLL_LOCK_KEY = "imagecloud:ai:poll-lock";

    /** 轮询锁的过期时间，需略大于单轮轮询耗时。 */
    private static final Duration POLL_LOCK_TTL = Duration.ofSeconds(10);

    /** 排队任务超过该时长仍未被消费时，由低频扫描兜底提交。 */
    private static final Duration PENDING_SWEEP_DELAY = Duration.ofSeconds(15);

    /** 扩图方向：四周。 */
    private static final String DIRECTION_ALL = "ALL";

    /** 扩图方向：左右。 */
    private static final String DIRECTION_HORIZONTAL = "HORIZONTAL";

    /** 扩图方向：上下。 */
    private static final String DIRECTION_VERTICAL = "VERTICAL";

    private final AiEditTaskMapper aiEditTaskMapper;
    private final AiEditQuotaMapper aiEditQuotaMapper;
    private final CosUtil cosUtil;
    private final AiEditProperties properties;
    private final Map<AiEditProvider, AiImageEditProvider> providers;
    private final UserService userService;
    private final TransactionTemplate transactionTemplate;
    private final RabbitTemplate rabbitTemplate;
    private final StringRedisTemplate redisTemplate;

    /**
     * 注入任务访问器、存储工具、配置、厂商实现与事务模板。
     *
     * @param aiEditTaskMapper AI 改图任务数据访问接口
     * @param aiEditQuotaMapper AI 改图额度余额数据访问接口
     * @param cosUtil COS 通用对象操作
     * @param properties AI 改图配置
     * @param providerList 已注册的厂商实现
     * @param userService 用户服务，用于判断管理员与 VIP 状态
     * @param transactionManager 事务管理器，用于把扣减额度与状态流转包在同一个事务内
     */
    public AiEditServiceImpl(AiEditTaskMapper aiEditTaskMapper,
                             AiEditQuotaMapper aiEditQuotaMapper,
                             CosUtil cosUtil,
                             AiEditProperties properties,
                             List<AiImageEditProvider> providerList,
                             UserService userService,
                             PlatformTransactionManager transactionManager,
                             RabbitTemplate rabbitTemplate,
                             StringRedisTemplate redisTemplate) {
        this.aiEditTaskMapper = aiEditTaskMapper;
        this.aiEditQuotaMapper = aiEditQuotaMapper;
        this.cosUtil = cosUtil;
        this.properties = properties;
        this.providers = providerList.stream()
                .collect(Collectors.toMap(AiImageEditProvider::type, provider -> provider));
        this.userService = userService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.rabbitTemplate = rabbitTemplate;
        this.redisTemplate = redisTemplate;
    }

    @Override
    public AiEditTaskVo submit(Long userId, AiEditRequest request) {
        ThrowUtils.throwIf(request == null || request.getFeature() == null,
                ErrorCode.VALIDATION_FAILED, "请选择 AI 改图功能");
        AiEditFeature feature = request.getFeature();
        validateFile(request.getFile(), "请选择需要处理的图片");
        if (feature == AiEditFeature.INPAINT) {
            validateFile(request.getMask(), "请先涂抹需要消除的区域");
        }
        // 扩图参数只做校验，放在扣减额度之前，避免非法参数占用点数。
        if (feature == AiEditFeature.EXPAND) {
            validateExpand(request);
        }

        UserAccount account = userService.findAccountForAuthentication(userId);
        ThrowUtils.throwIf(account == null, ErrorCode.INVALID_ACCESS_TOKEN);
        boolean admin = UserConstant.ROLE_ADMIN.equals(account.getPlatformRole());
        // 并发预检用于快速失败，最终由任务表的唯一索引兜底。
        ThrowUtils.throwIf(aiEditTaskMapper.countActiveTasks(userId) > 0,
                ErrorCode.AI_EDIT_TASK_CONFLICT);
        // 管理员不消耗额度，任务点数记为 0，返还与统计都会自动跳过。
        int cost = admin ? 0 : properties.pointsOf(feature);
        // 只读预检减少额度不足时的临时对象上传，最终以事务内的原子扣减为准。
        if (!admin && usedPointsOf(userId) + cost > properties.getVipMonthlyPoints()) {
            ThrowUtils.throwException(ErrorCode.AI_EDIT_QUOTA_EXCEEDED, quotaMessage(userId));
        }

        // 上传属于网络 IO，放在事务外；失败时尚未扣减额度。
        String inputObjectKey = uploadTemporary(request.getFile(), AiEditConstant.INPUT_PREFIX);
        String maskObjectKey = feature == AiEditFeature.INPAINT
                ? uploadTemporary(request.getMask(), AiEditConstant.MASK_PREFIX) : null;
        String prompt = resolvePrompt(feature, request.getPrompt());
        String period = currentPeriod();

        AiEditTask task = new AiEditTask();
        task.setUserId(userId);
        task.setFeature(feature.name());
        task.setStatus(AiEditTaskStatus.PENDING.name());
        task.setProvider(providerOf(feature).name());
        task.setInputObjectKey(inputObjectKey);
        task.setMaskObjectKey(maskObjectKey);
        task.setPrompt(prompt);
        task.setPointsCost(cost);
        if (feature == AiEditFeature.EXPAND) {
            // 扩图参数落库，定时调度不依赖原始请求对象。
            task.setExpandDirection(normalizeDirection(request));
            task.setExpandScale(normalizeScale(request));
        }
        try {
            // 扣减额度与插入任务同事务，避免出现扣了点却没有任务的情况。
            transactionTemplate.executeWithoutResult(status -> {
                if (!admin) {
                    deductQuota(userId, period, cost);
                }
                aiEditTaskMapper.insert(task);
            });
        } catch (DuplicateKeyException exception) {
            // 并发提交被唯一索引拦截时事务已回滚，额度不会重复扣减。
            ThrowUtils.throwException(ErrorCode.AI_EDIT_TASK_CONFLICT, "已有进行中的任务，请等待完成");
        }
        // 事务已提交，再投递分发消息；投递失败由低频扫描兜底。
        publishDispatchMessage(task.getId());
        log.info("AI edit task submitted, taskId={}, userId={}, feature={}, points={}",
                task.getId(), userId, feature, cost);
        return toVo(aiEditTaskMapper.selectById(task.getId()));
    }

    @Override
    public AiEditTaskVo getTask(Long userId, Long taskId) {
        AiEditTask task = requireOwnedTask(userId, taskId);
        return toVo(task);
    }

    @Override
    public void cancel(Long userId, Long taskId) {
        AiEditTask task = requireOwnedTask(userId, taskId);
        transactionTemplate.executeWithoutResult(status -> {
            int rows = aiEditTaskMapper.update(null, new LambdaUpdateWrapper<AiEditTask>()
                    .eq(AiEditTask::getId, taskId)
                    .eq(AiEditTask::getUserId, userId)
                    .in(AiEditTask::getStatus, AiEditTaskStatus.PENDING.name(), AiEditTaskStatus.RUNNING.name())
                    .set(AiEditTask::getStatus, AiEditTaskStatus.CANCELED.name())
                    .set(AiEditTask::getFinishedAt, LocalDateTime.now()));
            ThrowUtils.throwIf(rows == 0, ErrorCode.CONFLICT, "任务已结束，无法取消");
            // 状态变更与返还同事务，任一步失败一起回滚，避免取消成功却没退点数。
            refundQuotaForTask(task);
        });
        log.info("AI edit task canceled, taskId={}, userId={}", taskId, userId);
    }

    @Override
    public AiEditQuotaVo getQuota(Long userId) {
        UserAccount account = userService.findAccountForAuthentication(userId);
        ThrowUtils.throwIf(account == null, ErrorCode.INVALID_ACCESS_TOKEN);
        boolean admin = UserConstant.ROLE_ADMIN.equals(account.getPlatformRole());
        boolean vip = UserConstant.ROLE_VIP.equals(account.getPlatformRole())
                && account.getVipExpiresAt() != null
                && !account.getVipExpiresAt().isBefore(LocalDate.now());

        AiEditQuotaVo vo = new AiEditQuotaVo();
        vo.setAvailable(admin || vip);
        int limit = admin || vip ? properties.getVipMonthlyPoints() : 0;
        int used = admin ? 0 : usedPointsOf(userId);
        vo.setMonthlyPoints(limit);
        vo.setUsedPoints(used);
        vo.setRemainingPoints(admin ? -1 : Math.max(0, limit - used));
        vo.setFeatures(buildFeatureCosts(admin, Math.max(0, limit - used)));
        return vo;
    }

    @Override
    public void dispatchTask(Long taskId) {
        AiEditTask task = aiEditTaskMapper.selectById(taskId);
        if (task == null || !AiEditTaskStatus.PENDING.name().equals(task.getStatus())) {
            // 重复投递或已被其他实例抢占，直接忽略。
            return;
        }
        startTask(task);
    }

    @Override
    public void pollRunningTasks() {
        String token = UUID.randomUUID().toString();
        // 多实例下只允许一个实例轮询，避免重复调用厂商；单实例同样安全。
        Boolean acquired = redisTemplate.opsForValue()
                .setIfAbsent(POLL_LOCK_KEY, token, POLL_LOCK_TTL);
        if (!Boolean.TRUE.equals(acquired)) {
            return;
        }
        try {
            List<AiEditTask> running = aiEditTaskMapper.selectList(new LambdaQueryWrapper<AiEditTask>()
                    .eq(AiEditTask::getStatus, AiEditTaskStatus.RUNNING.name())
                    .orderByAsc(AiEditTask::getStartedAt)
                    .last("LIMIT " + POLL_BATCH_SIZE));
            for (AiEditTask task : running) {
                pollTask(task);
            }
        } finally {
            // 只释放自己持有的锁，避免误删其他实例的锁。
            if (token.equals(redisTemplate.opsForValue().get(POLL_LOCK_KEY))) {
                redisTemplate.delete(POLL_LOCK_KEY);
            }
        }
    }

    @Override
    public void sweepPendingTasks() {
        List<AiEditTask> pending = aiEditTaskMapper.selectList(new LambdaQueryWrapper<AiEditTask>()
                .eq(AiEditTask::getStatus, AiEditTaskStatus.PENDING.name())
                .lt(AiEditTask::getCreatedAt, LocalDateTime.now().minus(PENDING_SWEEP_DELAY))
                .orderByAsc(AiEditTask::getCreatedAt)
                .last("LIMIT " + DISPATCH_BATCH_SIZE));
        for (AiEditTask task : pending) {
            // 消息可能丢失，低频扫描直接提交，与消费端抢占互不影响。
            startTask(task);
        }
    }

    /**
     * 抢占排队任务并提交厂商，同步厂商直接产出结果，异步厂商只记录厂商任务 ID。
     *
     * @param task 排队中的任务
     */
    private void startTask(AiEditTask task) {
        int rows = aiEditTaskMapper.update(null, new LambdaUpdateWrapper<AiEditTask>()
                .eq(AiEditTask::getId, task.getId())
                .eq(AiEditTask::getStatus, AiEditTaskStatus.PENDING.name())
                .set(AiEditTask::getStatus, AiEditTaskStatus.RUNNING.name())
                .set(AiEditTask::getStartedAt, LocalDateTime.now()));
        if (rows == 0) {
            return;
        }
        try {
            AiImageEditProvider provider = providers.get(AiEditProvider.valueOf(task.getProvider()));
            ThrowUtils.throwIf(provider == null, ErrorCode.AI_EDIT_PROVIDER_ERROR, "未找到可用的 AI 服务");
            AiEditSubmitResult submitted = provider.submit(buildCommand(task));
            if (submitted.isCompleted()) {
                finishTask(task, submitted.getResultUrl());
            } else {
                aiEditTaskMapper.update(null, new LambdaUpdateWrapper<AiEditTask>()
                        .eq(AiEditTask::getId, task.getId())
                        .eq(AiEditTask::getStatus, AiEditTaskStatus.RUNNING.name())
                        .set(AiEditTask::getProviderTaskId, submitted.getProviderTaskId()));
            }
        } catch (BusinessException exception) {
            log.warn("AI edit task failed, taskId={}, code={}, message={}",
                    task.getId(), exception.getErrorCode().getCode(), exception.getMessage());
            failTask(task.getId(), String.valueOf(exception.getErrorCode().getCode()), exception.getMessage());
        } catch (Exception exception) {
            log.error("AI edit task failed unexpectedly, taskId={}", task.getId(), exception);
            failTask(task.getId(), "INTERNAL_ERROR", "AI 改图失败，请稍后重试");
        }
    }

    /**
     * 对进行中的任务做一次厂商轮询，未完成时留到下次调度继续。
     * 超过任务超时时间仍未结束的任务直接判定失败，避免进程重启或厂商无响应导致点数永久占用。
     *
     * @param task 进行中的任务
     */
    private void pollTask(AiEditTask task) {
        // 以开始时间为基准，缺失时回退到创建时间，避免异常数据导致任务永久卡在进行中。
        LocalDateTime reference = task.getStartedAt() != null ? task.getStartedAt() : task.getCreatedAt();
        if (reference != null
                && Duration.between(reference, LocalDateTime.now())
                .toMillis() > properties.getTaskTimeout().toMillis()) {
            log.warn("AI edit task timed out, taskId={}", task.getId());
            failTask(task.getId(), "TIMEOUT", "AI 生成超时，请稍后重试");
            return;
        }
        if (!StringUtils.hasText(task.getProviderTaskId())) {
            return;
        }
        try {
            AiImageEditProvider provider = providers.get(AiEditProvider.valueOf(task.getProvider()));
            ThrowUtils.throwIf(provider == null, ErrorCode.AI_EDIT_PROVIDER_ERROR, "未找到可用的 AI 服务");
            AiEditPollResult poll = provider.poll(task.getProviderTaskId());
            if (poll.getStatus() == AiEditTaskStatus.SUCCEEDED) {
                finishTask(task, poll.getResultUrl());
            } else if (poll.getStatus() == AiEditTaskStatus.FAILED) {
                failTask(task.getId(), String.valueOf(ErrorCode.AI_EDIT_PROVIDER_ERROR.getCode()),
                        StringUtils.hasText(poll.getErrorMessage()) ? poll.getErrorMessage() : "AI 生成失败");
            }
        } catch (BusinessException exception) {
            log.warn("AI edit task poll failed, taskId={}, code={}, message={}",
                    task.getId(), exception.getErrorCode().getCode(), exception.getMessage());
            failTask(task.getId(), String.valueOf(exception.getErrorCode().getCode()), exception.getMessage());
        } catch (Exception exception) {
            // 网络等瞬时异常不立即终止，交由超时兜底继续重试。
            log.warn("AI edit task poll error, taskId={}, message={}", task.getId(), exception.getMessage());
        }
    }

    /**
     * 转存结果并标记成功，状态条件更新保证多实例下只有一次生效。
     *
     * @param task 进行中的任务
     * @param resultUrl 厂商结果地址
     */
    private void finishTask(AiEditTask task, String resultUrl) {
        String resultObjectKey = transferResult(task, resultUrl);
        int rows = aiEditTaskMapper.update(null, new LambdaUpdateWrapper<AiEditTask>()
                .eq(AiEditTask::getId, task.getId())
                .eq(AiEditTask::getStatus, AiEditTaskStatus.RUNNING.name())
                .set(AiEditTask::getStatus, AiEditTaskStatus.SUCCEEDED.name())
                .set(AiEditTask::getResultObjectKey, resultObjectKey)
                .set(AiEditTask::getFinishedAt, LocalDateTime.now()));
        if (rows > 0) {
            log.info("AI edit task succeeded, taskId={}, feature={}", task.getId(), task.getFeature());
        }
    }

    /**
     * 标记任务失败并在同一事务内返还点数，任一步失败一起回滚，下一次调度重试。
     *
     * @param taskId 任务 ID
     * @param errorCode 错误码
     * @param errorMessage 失败原因
     */
    private void failTask(Long taskId, String errorCode, String errorMessage) {
        String message = errorMessage != null && errorMessage.length() > 512
                ? errorMessage.substring(0, 512) : errorMessage;
        try {
            transactionTemplate.executeWithoutResult(status -> {
                int rows = aiEditTaskMapper.update(null, new LambdaUpdateWrapper<AiEditTask>()
                        .eq(AiEditTask::getId, taskId)
                        .in(AiEditTask::getStatus, AiEditTaskStatus.PENDING.name(), AiEditTaskStatus.RUNNING.name())
                        .set(AiEditTask::getStatus, AiEditTaskStatus.FAILED.name())
                        .set(AiEditTask::getErrorCode, errorCode)
                        .set(AiEditTask::getErrorMessage, message)
                        .set(AiEditTask::getFinishedAt, LocalDateTime.now()));
                if (rows > 0) {
                    refundQuotaForTask(aiEditTaskMapper.selectById(taskId));
                }
            });
        } catch (RuntimeException exception) {
            // 事务失败时任务仍处于进行中，下一次调度会重新处理并再次尝试返还。
            log.warn("Failed to mark AI edit task as failed, taskId={}", taskId, exception);
        }
    }

    /**
     * 组装厂商请求参数，扩图参数从任务表读取，不依赖原始请求对象。
     *
     * @param task 已入库的任务
     * @return 厂商请求参数
     */
    private AiImageEditCommand buildCommand(AiEditTask task) {
        AiImageEditCommand command = new AiImageEditCommand();
        command.setFeature(AiEditFeature.valueOf(task.getFeature()));
        command.setInputObjectKey(task.getInputObjectKey());
        command.setMaskObjectKey(task.getMaskObjectKey());
        command.setBaseImageUrl(cosUtil.getObjectUrl(task.getInputObjectKey()));
        if (StringUtils.hasText(task.getMaskObjectKey())) {
            command.setMaskImageUrl(cosUtil.getObjectUrl(task.getMaskObjectKey()));
        }
        command.setPrompt(task.getPrompt());
        applyExpandToCommand(command, task);
        return command;
    }

    /**
     * 把厂商结果地址转存到临时目录，本桶结果直接复用对象键。
     *
     * @param resultUrl 厂商返回的结果地址
     * @return 结果对象键
     */
    private String transferResult(AiEditTask task, String resultUrl) {
        ThrowUtils.throwIf(!StringUtils.hasText(resultUrl),
                ErrorCode.AI_EDIT_PROVIDER_ERROR, "AI 未返回结果图");
        String existingKey = cosUtil.resolveObjectKey(resultUrl);
        if (existingKey != null) {
            return existingKey;
        }
        String extension = resolveTargetExtension(task);
        String resultObjectKey = AiEditConstant.RESULT_PREFIX + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
                + "_" + UUID.randomUUID() + "." + extension;
        byte[] content = convertResultFormat(downloadResult(resultUrl), extension);
        try (InputStream inputStream = new ByteArrayInputStream(content)) {
            return cosUtil.uploadStream(inputStream, content.length, contentTypeOf(extension), resultObjectKey);
        } catch (IOException exception) {
            log.error("Failed to store AI result, objectKey={}", resultObjectKey, exception);
            ThrowUtils.throwException(ErrorCode.AI_EDIT_PROVIDER_ERROR, "AI 结果图保存失败，请稍后重试");
            return null;
        }
    }

    /**
     * 下载厂商返回的结果图。
     * 厂商地址自带签名 query，必须按 URI 原样请求，避免客户端二次编码导致 OSS 验签失败。
     *
     * @param resultUrl 厂商结果地址
     * @return 图片字节内容
     */
    private byte[] downloadResult(String resultUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5_000);
        factory.setReadTimeout(30_000);
        byte[] content;
        try {
            content = RestClient.builder().requestFactory(factory).build()
                    .get().uri(URI.create(resultUrl)).retrieve().body(byte[].class);
        } catch (Exception exception) {
            // 结果地址带签名，不写入日志，只记录异常本身。
            log.error("Failed to download AI result", exception);
            ThrowUtils.throwException(ErrorCode.AI_EDIT_PROVIDER_ERROR, "AI 结果图下载失败，请稍后重试");
            return null;
        }
        ThrowUtils.throwIf(content == null || content.length == 0,
                ErrorCode.AI_EDIT_PROVIDER_ERROR, "AI 结果图为空");
        return content;
    }

    /**
     * 根据结果图扩展名返回写入 COS 时使用的 MIME 类型。
     *
     * @param extension 小写扩展名
     * @return MIME 类型
     */
    private String contentTypeOf(String extension) {
        return switch (extension) {
            case "jpg", "jpeg" -> MediaType.IMAGE_JPEG_VALUE;
            case "png" -> MediaType.IMAGE_PNG_VALUE;
            default -> MediaType.APPLICATION_OCTET_STREAM_VALUE;
        };
    }

    /**
     * 上传单个文件到临时前缀，文件名由日期与随机串生成。
     *
     * @param file 待上传文件
     * @param prefix 目标前缀
     * @return 对象键
     */
    private String uploadTemporary(MultipartFile file, String prefix) {
        String extension = StringUtils.getFilenameExtension(file.getOriginalFilename());
        extension = extension == null ? "" : extension.toLowerCase(Locale.ROOT);
        String objectKey = prefix + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
                + "_" + UUID.randomUUID() + "." + extension;
        cosUtil.uploadFile(file, objectKey, null);
        return objectKey;
    }

    /**
     * 校验上传文件存在、格式受支持且不超过 10MB。
     *
     * @param file 待校验文件
     * @param emptyMessage 文件缺失时的提示
     */
    private void validateFile(MultipartFile file, String emptyMessage) {
        ThrowUtils.throwIf(file == null || file.isEmpty(), ErrorCode.VALIDATION_FAILED, emptyMessage);
        ThrowUtils.throwIf(file.getSize() > MAX_UPLOAD_SIZE, ErrorCode.PAYLOAD_TOO_LARGE, "单张图片不能超过 10MB");
        String extension = StringUtils.getFilenameExtension(file.getOriginalFilename());
        ThrowUtils.throwIf(extension == null
                        || !IMAGE_EXTENSIONS.contains(extension.toLowerCase(Locale.ROOT)),
                ErrorCode.UNSUPPORTED_MEDIA_TYPE, "仅支持 jpg、jpeg、png、webp、bmp、tif、tiff 图片");
    }

    /**
     * 生成提示词：空值使用功能默认文案，超长截断到厂商上限。
     *
     * @param feature 功能类型
     * @param prompt 用户输入
     * @return 最终提示词
     */
    private String resolvePrompt(AiEditFeature feature, String prompt) {
        String value = TextUtils.stripToNull(prompt);
        if (value == null) {
            value = switch (feature) {
                case EXPAND -> AiEditConstant.DEFAULT_EXPAND_PROMPT;
                case INPAINT -> AiEditConstant.DEFAULT_INPAINT_PROMPT;
                case MATTING -> AiEditConstant.DEFAULT_MATTING_PROMPT;
            };
        }
        return value.length() > AiEditConstant.MAX_PROMPT_LENGTH
                ? value.substring(0, AiEditConstant.MAX_PROMPT_LENGTH) : value;
    }

    /**
     * 校验扩图比例与方向，非法参数在提交阶段直接返回给用户。
     *
     * @param request 原始请求
     */
    private void validateExpand(AiEditRequest request) {
        double scale = normalizeScale(request);
        ThrowUtils.throwIf(scale < AiEditConstant.MIN_EXPAND_SCALE || scale > AiEditConstant.MAX_EXPAND_SCALE,
                ErrorCode.VALIDATION_FAILED, "扩图比例需在 1.05 到 2.0 之间");
        String direction = normalizeDirection(request);
        ThrowUtils.throwIf(!DIRECTION_ALL.equals(direction) && !DIRECTION_HORIZONTAL.equals(direction)
                        && !DIRECTION_VERTICAL.equals(direction),
                ErrorCode.VALIDATION_FAILED, "扩图方向无效");
    }

    /**
     * 归一化扩图方向，未指定时默认四周扩展。
     *
     * @param request 原始请求
     * @return 大写的扩图方向
     */
    private String normalizeDirection(AiEditRequest request) {
        return StringUtils.hasText(request.getExpandDirection())
                ? request.getExpandDirection().toUpperCase(Locale.ROOT) : DIRECTION_ALL;
    }

    /**
     * 归一化扩图比例，未指定时使用默认值。
     *
     * @param request 原始请求
     * @return 扩图比例
     */
    private double normalizeScale(AiEditRequest request) {
        return request.getExpandScale() == null ? DEFAULT_EXPAND_SCALE : request.getExpandScale();
    }

    /**
     * 按扩图方向把比例写入厂商请求，非扩图功能保持四周不扩展。
     *
     * @param command 厂商请求参数
     * @param task 已入库的任务，携带扩图方向与比例
     */
    private void applyExpandToCommand(AiImageEditCommand command, AiEditTask task) {
        if (command.getFeature() != AiEditFeature.EXPAND) {
            return;
        }
        double scale = task.getExpandScale() == null ? DEFAULT_EXPAND_SCALE : task.getExpandScale();
        String direction = StringUtils.hasText(task.getExpandDirection())
                ? task.getExpandDirection() : DIRECTION_ALL;
        boolean horizontal = DIRECTION_ALL.equals(direction) || DIRECTION_HORIZONTAL.equals(direction);
        boolean vertical = DIRECTION_ALL.equals(direction) || DIRECTION_VERTICAL.equals(direction);
        command.setLeftScale(horizontal ? scale : 1.0);
        command.setRightScale(horizontal ? scale : 1.0);
        command.setTopScale(vertical ? scale : 1.0);
        command.setBottomScale(vertical ? scale : 1.0);
    }

    /**
     * 查询任务并校验归属。
     *
     * @param userId 当前用户 ID
     * @param taskId 任务 ID
     * @return 任务记录
     */
    private AiEditTask requireOwnedTask(Long userId, Long taskId) {
        ThrowUtils.throwIf(taskId == null || taskId <= 0, ErrorCode.VALIDATION_FAILED, "任务 ID 无效");
        AiEditTask task = aiEditTaskMapper.selectById(taskId);
        ThrowUtils.throwIf(task == null || !userId.equals(task.getUserId()),
                ErrorCode.RESOURCE_NOT_FOUND, "任务不存在");
        return task;
    }

    /**
     * 功能对应的厂商：扩图与消除走百炼，抠图走数据万象。
     *
     * @param feature 功能类型
     * @return 厂商枚举
     */
    private AiEditProvider providerOf(AiEditFeature feature) {
        return feature == AiEditFeature.MATTING ? AiEditProvider.COS_CI : AiEditProvider.DASHSCOPE;
    }

    /**
     * 结果图格式跟随提交的输入图：抠图固定 PNG 以保留透明通道，其余按输入扩展名输出 JPG 或 PNG。
     *
     * @param task 任务记录
     * @return 目标扩展名
     */
    private String resolveTargetExtension(AiEditTask task) {
        if (AiEditFeature.MATTING.name().equals(task.getFeature())) {
            return "png";
        }
        String extension = StringUtils.getFilenameExtension(task.getInputObjectKey());
        return extension != null && JPEG_EXTENSIONS.contains(extension.toLowerCase(Locale.ROOT)) ? "jpg" : "png";
    }

    /**
     * 把厂商返回的图片转换为目标格式。
     * 已经符合目标格式时直接复用原始字节，避免重复编码造成画质损失。
     *
     * @param content 厂商返回的图片字节
     * @param extension 目标扩展名
     * @return 转换后的图片字节
     */
    private byte[] convertResultFormat(byte[] content, String extension) {
        boolean targetJpeg = "jpg".equals(extension);
        if (targetJpeg ? isJpeg(content) : isPng(content)) {
            return content;
        }
        BufferedImage image;
        try {
            image = ImageIO.read(new ByteArrayInputStream(content));
        } catch (IOException exception) {
            log.warn("Failed to decode AI result for format conversion", exception);
            return content;
        }
        if (image == null) {
            return content;
        }
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            if (targetJpeg) {
                // JPEG 不支持透明通道，先铺白底再写入，避免透明区域变黑。
                BufferedImage rgb = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
                Graphics2D graphics = rgb.createGraphics();
                graphics.setColor(Color.WHITE);
                graphics.fillRect(0, 0, rgb.getWidth(), rgb.getHeight());
                graphics.drawImage(image, 0, 0, null);
                graphics.dispose();
                ImageIO.write(rgb, "jpg", output);
            } else {
                ImageIO.write(image, "png", output);
            }
            return output.toByteArray();
        } catch (IOException exception) {
            log.warn("Failed to convert AI result format, extension={}", extension, exception);
            return content;
        }
    }

    /**
     * 判断字节内容是否为 PNG。
     *
     * @param content 图片字节
     * @return 是否为 PNG
     */
    private boolean isPng(byte[] content) {
        return content.length > 8 && (content[0] & 0xFF) == 0x89 && content[1] == 0x50
                && content[2] == 0x4E && content[3] == 0x47;
    }

    /**
     * 判断字节内容是否为 JPEG。
     *
     * @param content 图片字节
     * @return 是否为 JPEG
     */
    private boolean isJpeg(byte[] content) {
        return content.length > 3 && (content[0] & 0xFF) == 0xFF && (content[1] & 0xFF) == 0xD8;
    }

    /**
     * 构建各功能点数与可生成次数。
     *
     * @param admin 是否管理员
     * @param remaining 剩余点数
     * @return 功能列表
     */
    private List<AiEditFeatureCostVo> buildFeatureCosts(boolean admin, int remaining) {
        Map<AiEditFeature, String> labels = new LinkedHashMap<>();
        labels.put(AiEditFeature.EXPAND, "AI 扩图");
        labels.put(AiEditFeature.MATTING, "智能抠图");
        labels.put(AiEditFeature.INPAINT, "局部消除");
        List<AiEditFeatureCostVo> features = new ArrayList<>();
        labels.forEach((feature, label) -> {
            AiEditFeatureCostVo vo = new AiEditFeatureCostVo();
            vo.setFeature(feature.name());
            vo.setLabel(label);
            vo.setPoints(properties.pointsOf(feature));
            vo.setRemainingTimes(admin ? -1 : remaining / properties.pointsOf(feature));
            features.add(vo);
        });
        return features;
    }

    /**
     * 把实体转换为前端展示的任务状态。
     *
     * @param task 任务记录
     * @return 任务状态视图
     */
    private AiEditTaskVo toVo(AiEditTask task) {
        AiEditTaskVo vo = new AiEditTaskVo();
        vo.setId(task.getId());
        vo.setFeature(task.getFeature());
        vo.setFeatureLabel(featureLabel(task.getFeature()));
        vo.setStatus(task.getStatus());
        vo.setPrompt(task.getPrompt());
        vo.setPointsCost(task.getPointsCost());
        vo.setErrorMessage(task.getErrorMessage());
        vo.setCreatedAt(task.getCreatedAt());
        vo.setFinishedAt(task.getFinishedAt());
        if (StringUtils.hasText(task.getResultObjectKey())) {
            vo.setResultUrl(cosUtil.getObjectUrl(task.getResultObjectKey()));
        }
        return vo;
    }

    /**
     * 功能类型的中文名称。
     *
     * @param feature 功能代码
     * @return 中文名称
     */
    private String featureLabel(String feature) {
        return switch (feature) {
            case "EXPAND" -> "AI 扩图";
            case "MATTING" -> "智能抠图";
            case "INPAINT" -> "局部消除";
            default -> feature;
        };
    }

    /**
     * 原子扣减本月额度，额度不足时直接抛出业务异常。
     *
     * @param userId 用户 ID
     * @param period 账期
     * @param cost 本次消耗点数
     */
    private void deductQuota(Long userId, String period, int cost) {
        aiEditQuotaMapper.insertIfAbsent(userId, period);
        int limit = properties.getVipMonthlyPoints();
        if (aiEditQuotaMapper.tryDeduct(userId, period, cost, limit) > 0) {
            return;
        }
        Integer used = aiEditQuotaMapper.selectUsedPoints(userId, period);
        ThrowUtils.throwException(ErrorCode.AI_EDIT_QUOTA_EXCEEDED,
                "本月 AI 改图额度不足，共 " + limit + " 点，已用 " + (used == null ? 0 : used) + " 点");
    }

    /**
     * 返还点数，失败时只记录日志；任务保持进行中，由下一次调度重新处理。
     *
     * @param userId 用户 ID
     * @param period 账期
     * @param cost 返还点数
     */
    private void refundQuota(Long userId, String period, int cost) {
        if (cost <= 0) {
            return;
        }
        if (aiEditQuotaMapper.refund(userId, period, cost) == 0) {
            log.warn("Failed to refund AI edit points, userId={}, period={}, cost={}", userId, period, cost);
        }
    }

    /**
     * 按任务创建账期返还点数，跨月失败也能退回到任务所属月份。
     *
     * @param task 任务记录
     */
    private void refundQuotaForTask(AiEditTask task) {
        if (task == null || task.getPointsCost() == null || task.getPointsCost() <= 0) {
            return;
        }
        LocalDateTime createdAt = task.getCreatedAt() == null ? LocalDateTime.now() : task.getCreatedAt();
        refundQuota(task.getUserId(), createdAt.format(PERIOD_FORMATTER), task.getPointsCost());
    }

    /**
     * 查询当前账期已用点数，没有余额行时视为零。
     *
     * @param userId 用户 ID
     * @return 已用点数
     */
    private int usedPointsOf(Long userId) {
        Integer used = aiEditQuotaMapper.selectUsedPoints(userId, currentPeriod());
        return used == null ? 0 : used;
    }

    /**
     * 当前账期，格式 yyyy-MM。
     *
     * @return 账期
     */
    private String currentPeriod() {
        return LocalDate.now().format(PERIOD_FORMATTER);
    }

    /**
     * 投递任务分发消息，失败仅记录日志，由低频扫描兜底。
     *
     * @param taskId 任务 ID
     */
    private void publishDispatchMessage(Long taskId) {
        try {
            rabbitTemplate.convertAndSend(AiTaskQueueConfig.AI_TASK_EXCHANGE,
                    AiTaskQueueConfig.AI_TASK_DISPATCH_ROUTING_KEY, taskId);
        } catch (Exception exception) {
            log.warn("Failed to publish AI dispatch message, taskId={}, will be swept later", taskId, exception);
        }
    }

    /**
     * 额度不足时的提示文案，包含总额度与已用点数。
     *
     * @param userId 用户 ID
     * @return 提示文案
     */
    private String quotaMessage(Long userId) {
        return "本月 AI 改图额度不足，共 " + properties.getVipMonthlyPoints()
                + " 点，已用 " + usedPointsOf(userId) + " 点";
    }
}
