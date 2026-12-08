package com.blank.imagecloud.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.bean.copier.CopyOptions;
import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.blank.imagecloud.common.ThrowUtils;
import com.blank.imagecloud.constant.ImageConstant;
import com.blank.imagecloud.constant.SpaceConstant;
import com.blank.imagecloud.constant.UserConstant;
import com.blank.imagecloud.models.dto.image.ImageQueryRequest;
import com.blank.imagecloud.models.dto.image.ImageSearchRequest;
import com.blank.imagecloud.models.dto.image.MyImageQueryRequest;
import com.blank.imagecloud.models.dto.image.SpaceImageQueryRequest;
import com.blank.imagecloud.models.entity.UserAccount;
import com.blank.imagecloud.models.vo.image.ImageDetailVo;
import com.blank.imagecloud.models.vo.image.ImagePageVo;
import com.blank.imagecloud.models.vo.image.ImageUploaderVo;
import com.blank.imagecloud.models.vo.image.ImageVo;
import com.blank.imagecloud.models.vo.image.MyImagePageVo;
import com.blank.imagecloud.models.vo.image.MyImageVo;
import com.blank.imagecloud.models.vo.image.RelatedImagePageVo;
import com.blank.imagecloud.service.UserService;
import com.blank.imagecloud.exception.ErrorCode;
import com.blank.imagecloud.mapper.ImageMapper;
import com.blank.imagecloud.models.vo.image.ImageUploadResultVo;
import com.blank.imagecloud.models.dto.image.AdminImageAuditRequest;
import com.blank.imagecloud.models.dto.image.ImageCreateRequest;
import com.blank.imagecloud.models.dto.image.AdminImageQueryRequest;
import com.blank.imagecloud.models.dto.image.AdminImageUpdateRequest;
import com.blank.imagecloud.models.dto.other.image.ImageColorRow;
import com.blank.imagecloud.models.dto.other.importer.ImageImportItem;
import com.blank.imagecloud.models.dto.other.search.ImageSearchHits;
import com.blank.imagecloud.models.dto.other.image.ViewCountDelta;
import com.blank.imagecloud.models.dto.image.ImageUploadMetaRequest;
import com.blank.imagecloud.models.dto.image.UploaderThumbnailRow;
import com.blank.imagecloud.models.dto.image.UserImageUpdateRequest;
import com.blank.imagecloud.models.entity.Image;
import com.blank.imagecloud.models.entity.Space;
import com.blank.imagecloud.models.vo.image.AdminImagePageVo;
import com.blank.imagecloud.models.vo.image.AdminImageVo;
import com.blank.imagecloud.models.vo.image.ImageUploadVo;
import com.blank.imagecloud.service.FavoriteService;
import com.blank.imagecloud.service.ImageSearchService;
import com.blank.imagecloud.service.ImageService;
import com.blank.imagecloud.service.SpaceService;
import com.blank.imagecloud.utils.CosUtil;
import com.blank.imagecloud.utils.ImageColorUtil;
import com.blank.imagecloud.utils.ImageNameUtil;
import com.blank.imagecloud.utils.TextUtils;
import com.blank.imagecloud.utils.manager.CosManager;
import com.blank.imagecloud.utils.ImageUploadSignature;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

/** 实现用户图片上传、待审核创建以及管理员图片管理。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ImageServiceImpl implements ImageService {

    /** 浏览量增量 ZSET 分片数量，按图片 ID 取模分散单键写热点，调整会导致旧分片增量无人消费。 */
    private static final int VIEW_DELTA_SLOT_COUNT = 8;

    /** 浏览量增量 ZSET 键前缀，member 为图片 ID，score 为未刷入数据库的累计增量。 */
    private static final String VIEW_DELTA_KEY_PREFIX = "imagecloud:image:view-pending:";

    /** 浏览量刷库分布式锁键，同一轮仅一个实例执行。 */
    private static final String VIEW_FLUSH_LOCK_KEY = "imagecloud:image:view-flush-lock";

    /** 原子扣减已刷增量的 Lua 脚本，防止读取到删除间隙内新到达的增量被误删。 */
    private static final RedisScript<Long> CONSUME_DELTAS_SCRIPT = loadScript("scripts/consume-view-deltas.lua");

    /** 比对令牌释放刷库锁的 Lua 脚本，避免误删其他实例持有的锁。 */
    private static final RedisScript<Long> RELEASE_LOCK_SCRIPT = loadScript("scripts/release-flush-lock.lua");

    /** 单轮刷库允许处理的最大图片数量，防止极端积压时长时间占用数据库连接。 */
    private static final long MAX_IMAGES_PER_ROUND = 5000L;

    /** 单轮刷库时间预算，超时后剩余增量留待下一轮。 */
    private static final Duration TIME_BUDGET = Duration.ofSeconds(45);

    /** 刷库分布式锁 TTL，兜底实例崩溃后锁自动释放，必须严格大于时间预算。 */
    private static final Duration LOCK_TTL = Duration.ofSeconds(90);

    /** 单条批量 UPDATE 语句允许携带的最大图片数量，远低于 MySQL 单包上限。 */
    private static final int BATCH_SIZE = 500;

    /** 各分片剩余待刷图片总数超过该阈值时输出告警日志。 */
    private static final long BACKLOG_WARN_THRESHOLD = 10_000L;

    private final ImageMapper imageMapper;
    private final CosManager cosManager;
    private final CosUtil cosUtil;
    private final ImageUploadSignature imageUploadSignature;
    private final UserService userService;
    private final ImageSearchService imageSearchService;
    private final FavoriteService favoriteService;
    private final SpaceService spaceService;
    private final PlatformTransactionManager transactionManager;
    private final StringRedisTemplate redisTemplate;
    /** 按管理员暂存的审核队列打散种子，仅用于翻页时保持顺序稳定。 */
    private final Map<Long, Long> shuffleSeeds = new ConcurrentHashMap<>();

    /**
     * 独立上传文件，返回原图、压缩图访问地址及图片属性。
     * 指定空间时先校验写入权限与剩余容量，容量不足直接拒绝，避免产生无用的存储对象。
     *
     * @param operatorId 已通过账号鉴权的上传者 ID
     * @param file 待上传的图片文件
     * @param spaceId 目标空间 ID，为空表示公共图库
     * @return 原图、压缩图访问地址及数据万象识别的图片属性
     */
    @Override
    public ImageUploadResultVo uploadImage(Long operatorId, MultipartFile file, Long spaceId) {
        ThrowUtils.throwIf(operatorId == null || operatorId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        if (spaceId != null) {
            spaceService.assertWritableCapacity(operatorId, spaceId);
        }
        ImageUploadVo uploaded = cosManager.uploadImage(file, ImageConstant.DEFAULT_STORAGE_PREFIX);
        ImageUploadResultVo response = new ImageUploadResultVo();
        response.setImageUrl(cosUtil.getObjectUrl(uploaded.getOriginalObjectKey()));
        response.setThumbnailUrl(cosUtil.getObjectUrl(uploaded.getThumbnailObjectKey()));
        // 规整回传属性后签名，服务端校验上传者、URL 和图片属性的绑定关系。
        ImageUploadMetaRequest meta = BeanUtil.copyProperties(uploaded, ImageUploadMetaRequest.class);
        BeanUtil.copyProperties(meta, response);
        response.setSignature(imageUploadSignature.sign(operatorId, response.getImageUrl(), meta));
        log.info("User uploaded image: operatorId={}, objectKey={}", operatorId, uploaded.getOriginalObjectKey());
        return response;
    }

    /**
     * 根据已上传图片 URL 与上传响应回传的属性，以单条插入保存图片信息。
     *
     * @param operatorId 已通过管理员鉴权的当前用户 ID
     * @param request 图片元数据、上传接口返回的 URL 及图片属性
     */
    @Override
    public void createByAdmin(Long operatorId, ImageCreateRequest request) {
        saveImage(operatorId, request, true);
    }

    /**
     * 校验用户上传签名，创建未审核图片，审核人、审核时间及审核信息初始为空。
     *
     * @param operatorId 当前登录用户 ID
     * @param request 用户提交的图片信息及上传签名，spaceId 可为空
     */
    @Override
    public void createByUser(Long operatorId, ImageCreateRequest request) {
        // 按请求记录空间归属，spaceId 为空表示图片没有所属空间。
        saveImage(operatorId, request, false);
    }

    /**
     * 保存管理员批量导入的图片，跳过前端上传签名校验，审核字段按管理员操作生成。
     * 来源地址仅由导入流程写入，普通上传保持为空。
     *
     * @param operatorId 已通过管理员鉴权的当前用户 ID，作为上传者和审核人
     * @param item 已完成对象存储转存的图片信息与来源地址
     * @return 新图片 ID
     */
    @Override
    public Long createByImport(Long operatorId, ImageImportItem item) {
        ThrowUtils.throwIf(operatorId == null || operatorId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(item == null, ErrorCode.VALIDATION_FAILED);
        String name = TextUtils.stripToNull(item.getName());
        String sourceUrl = TextUtils.stripToNull(item.getSourceUrl());
        ImageNameUtil.validate(name);
        ThrowUtils.throwIf(sourceUrl == null || sourceUrl.length() > ImageConstant.SOURCE_URL_MAX_LENGTH,
                ErrorCode.VALIDATION_FAILED, "图片来源地址不合法");
        ThrowUtils.throwIf(!StringUtils.hasText(item.getOriginalObjectKey())
                        || !StringUtils.hasText(item.getThumbnailObjectKey())
                        || !StringUtils.hasText(item.getFormat())
                        || !StringUtils.hasText(item.getOriginalFilename()),
                ErrorCode.VALIDATION_FAILED, "导入图片缺少存储信息");
        ThrowUtils.throwIf(item.getFileSize() == null || item.getFileSize() <= 0
                        || item.getWidth() == null || item.getWidth() <= 0
                        || item.getHeight() == null || item.getHeight() <= 0,
                ErrorCode.VALIDATION_FAILED, "导入图片属性不合法");

        Image image = new Image();
        // 只复制导入载体中存在的字段，tags 需要归一化后单独写入，避免把原始标签直接落库。
        BeanUtil.copyProperties(item, image, CopyOptions.create().setIgnoreProperties("tags"));
        image.setName(name);
        image.setDescription(TextUtils.truncateByCodePoints(TextUtils.stripToNull(item.getDescription()),
                ImageConstant.DESCRIPTION_MAX_LENGTH));
        image.setCategories(normalizeCategories(item.getCategories()));
        image.setTags(normalizeTags(item.getTags()));
        // 服务端独占字段：空间、上传者、可见性、浏览量和审核信息全部由服务端决定。
        image.setSpaceId(null);
        image.setUploaderId(operatorId);
        image.setVipOnly(ImageConstant.VIP_ONLY_DISABLED);
        image.setViewCount(0);
        Image audit = buildAuditSnapshot(operatorId, true);
        image.setAuditStatus(audit.getAuditStatus());
        image.setAuditMessage(audit.getAuditMessage());
        image.setAuditorId(audit.getAuditorId());
        image.setAuditTime(audit.getAuditTime());
        // 单条插入使用数据库自动提交，创建时间与初始编辑时间由数据库维护。
        ThrowUtils.throwIf(imageMapper.insert(image) != 1, ErrorCode.INTERNAL_ERROR);
        log.info("Admin imported image: operatorId={}, imageId={}, sourceUrl={}",
                operatorId, image.getId(), sourceUrl);
        // 导入图片审核直接通过，写库成功后投递索引同步，失败不影响导入结果。
        imageSearchService.publishIndexSync(image.getId());
        return image.getId();
    }

    /**
     * 复用图片组装与单条插入流程，审核策略由公共方法按操作者角色确定。
     *
     * @param operatorId 当前上传用户 ID
     * @param request 已校验的图片信息及上传属性
     * @param adminOperation 管理员创建时为 true，用户创建时为 false
     */
    private void saveImage(Long operatorId, ImageCreateRequest request, boolean adminOperation) {
        ThrowUtils.throwIf(operatorId == null || operatorId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(request == null || !StringUtils.hasText(request.getImageUrl()), ErrorCode.VALIDATION_FAILED);
        // 两个创建入口均校验上传者和上传属性的签名，审核策略仍由各自入口确定。
        imageUploadSignature.verify(operatorId, request.getImageUrl(), request.getImageMeta(), request.getSignature());
        ImageUploadVo uploaded = resolveUploadedImage(request.getImageUrl(), request.getImageMeta());
        Image image = new Image();
        BeanUtil.copyProperties(request, image, CopyOptions.create().ignoreNullValue()
                .setIgnoreProperties("tags", "imageUrl", "imageMeta", "signature"));
        ImageNameUtil.validate(image.getName());
        BeanUtil.copyProperties(uploaded, image);
        // 主色调由数据万象随上传属性返回，仅用于空间颜色筛选；缺失时保持为空，由回填任务补齐。
        image.setMainColor(ImageColorUtil.parseAve(request.getImageMeta().getAve()));
        image.setTags(normalizeTags(request.getTags()));
        // 手动上传未选择分类时统一写入「其它」，保证分类数组始终非空。
        image.setCategories(normalizeCategories(request.getCategories()));
        image.setUploaderId(operatorId);
        image.setVipOnly(request.getVipOnly() == null ? ImageConstant.VIP_ONLY_DISABLED : request.getVipOnly());
        image.setViewCount(0);
        // 管理员创建的图片固定进入公共图库，不归属任何空间。
        if (adminOperation) {
            image.setSpaceId(null);
            applyAudit(image, buildAuditSnapshot(operatorId, true));
            ThrowUtils.throwIf(imageMapper.insert(image) != 1, ErrorCode.INTERNAL_ERROR);
            log.info("Admin created image: operatorId={}, imageId={}", operatorId, image.getId());
            imageSearchService.publishIndexSync(image.getId());
            return;
        }
        // 未指定空间时进入公共图库，保持待审核流程。
        if (request.getSpaceId() == null) {
            applyAudit(image, buildAuditSnapshot(operatorId, false));
            ThrowUtils.throwIf(imageMapper.insert(image) != 1, ErrorCode.INTERNAL_ERROR);
            log.info("User created public image: operatorId={}, imageId={}", operatorId, image.getId());
            return;
        }
        // 空间内图片：校验写入权限与容量，免审核直接通过，不进入公共图库索引。
        Space space = spaceService.requireWritableSpace(operatorId, request.getSpaceId());
        image.setSpaceId(space.getId());
        applySpaceAudit(image);
        long bytes = image.getFileSize() == null ? 0L : image.getFileSize();
        // 容量扣减与图片插入必须同时成功，避免插入失败后空间容量被永久占用。
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            spaceService.consumeCapacity(space.getId(), bytes);
            ThrowUtils.throwIf(imageMapper.insert(image) != 1, ErrorCode.INTERNAL_ERROR);
        });
        log.info("User created space image: operatorId={}, imageId={}, spaceId={}",
                operatorId, image.getId(), space.getId());
    }

    /**
     * 将审核快照字段逐项写入待保存的图片。
     *
     * @param image 待保存的图片
     * @param snapshot 审核字段快照
     */
    private void applyAudit(Image image, Image snapshot) {
        image.setAuditStatus(snapshot.getAuditStatus());
        image.setAuditMessage(snapshot.getAuditMessage());
        image.setAuditorId(snapshot.getAuditorId());
        image.setAuditTime(snapshot.getAuditTime());
    }

    /**
     * 空间内图片免审核直接通过，审核人与审核时间留空，避免被误认为管理员审核结果。
     *
     * @param image 待保存的图片
     */
    private void applySpaceAudit(Image image) {
        image.setAuditStatus(ImageConstant.AUDIT_STATUS_APPROVED);
        image.setAuditMessage(SpaceConstant.AUDIT_MESSAGE_SPACE_AUTO_APPROVED);
        image.setAuditorId(null);
        image.setAuditTime(null);
    }

    /**
     * 按操作者角色生成审核字段：管理员操作自动通过并写入审核信息，普通用户操作回到待审核并清空审核痕迹。
     *
     * @param operatorId 当前操作者 ID，管理员场景作为审核人
     * @param adminOperation 是否为管理员操作
     * @return 仅包含审核字段的图片快照，插入时直接使用，更新时逐项写入以覆盖旧值
     */
    private Image buildAuditSnapshot(Long operatorId, boolean adminOperation) {
        Image snapshot = new Image();
        if (adminOperation) {
            snapshot.setAuditStatus(ImageConstant.AUDIT_STATUS_APPROVED);
            snapshot.setAuditMessage(ImageConstant.AUDIT_MESSAGE_ADMIN_AUTO_APPROVED);
            snapshot.setAuditorId(operatorId);
            snapshot.setAuditTime(LocalDateTime.now().truncatedTo(ChronoUnit.MILLIS));
        } else {
            snapshot.setAuditStatus(ImageConstant.AUDIT_STATUS_PENDING);
            snapshot.setAuditMessage(null);
            snapshot.setAuditorId(null);
            snapshot.setAuditTime(null);
        }
        return snapshot;
    }

    /**
     * 通过 MyBatis-Plus 按 ID 逻辑删除图片，保留对象存储中的原图和压缩图。
     *
     * @param operatorId 已通过管理员鉴权的当前用户 ID
     * @param id 目标图片 ID
     */
    @Override
    public void deleteByAdmin(Long operatorId, Long id) {
        ThrowUtils.throwIf(operatorId == null || operatorId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(id == null || id <= 0, ErrorCode.VALIDATION_FAILED);
        Image existing = imageMapper.selectById(id);
        ThrowUtils.throwIf(existing == null, ErrorCode.RESOURCE_NOT_FOUND);
        if (existing.getSpaceId() != null) {
            // 空间图片删除后需要同步释放容量，逻辑删除与容量扣减必须在同一事务内完成。
            long bytes = existing.getFileSize() == null ? 0L : existing.getFileSize();
            Long spaceId = existing.getSpaceId();
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                ThrowUtils.throwIf(imageMapper.deleteById(id) == 0, ErrorCode.RESOURCE_NOT_FOUND);
                spaceService.releaseCapacity(spaceId, bytes);
            });
        } else {
            // 公共图片逻辑删除沿用全局配置，单条更新使用自动提交。
            ThrowUtils.throwIf(imageMapper.deleteById(id) == 0, ErrorCode.RESOURCE_NOT_FOUND);
        }
        log.info("Admin deleted image: operatorId={}, imageId={}", operatorId, id);
        imageSearchService.publishIndexSync(id);
    }

    /**
     * 读取图片记录，并补全详情中的访问地址。
     *
     * @param id 目标图片 ID
     * @return 管理员可见的图片详情
     */
    @Override
    public AdminImageVo getAdminImage(Long id) {
        ThrowUtils.throwIf(id == null || id <= 0, ErrorCode.VALIDATION_FAILED);
        Image image = imageMapper.selectById(id);
        ThrowUtils.throwIf(image == null, ErrorCode.RESOURCE_NOT_FOUND);
        return toAdminImageVo(image);
    }

    /**
     * 按条件分页查询图片，条件同时生效，默认按图片 ID 倒序，shuffle 时按当前管理员打散。
     *
     * @param viewerId 当前管理员 ID，仅用于生成按人、按天稳定的打散种子
     * @param request 筛选条件与分页参数
     * @return 包含图片详情列表、总数和分页参数的结果
     */
    @Override
    public AdminImagePageVo pageAdminImages(Long viewerId, AdminImageQueryRequest request) {
        ThrowUtils.throwIf(viewerId == null || viewerId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        validateCreatedAtRange(request.getCreatedAtStart(), request.getCreatedAtEnd());
        // name 为字面包含匹配，显式转义下划线；分类按 JSON 数组元素精确匹配。
        // 未指定空间时默认只查询公共图库图片，指定空间时按该空间查询，空间图片不会混入审核队列。
        var query = Wrappers.<Image>lambdaQuery()
                .eq(request.getId() != null, Image::getId, request.getId())
                .eq(request.getUploaderId() != null, Image::getUploaderId, request.getUploaderId())
                .eq(request.getAuditStatus() != null, Image::getAuditStatus, request.getAuditStatus())
                .eq(request.getVipOnly() != null, Image::getVipOnly, request.getVipOnly())
                .apply(request.getName() != null, "name LIKE {0} ESCAPE '!'",
                        containsPattern(request.getName()))
                .apply(request.getCategory() != null, "JSON_CONTAINS(categories, JSON_QUOTE({0}))",
                        request.getCategory())
                .ge(request.getCreatedAtStart() != null, Image::getCreatedAt,
                        request.getCreatedAtStart())
                .le(request.getCreatedAtEnd() != null, Image::getCreatedAt,
                        request.getCreatedAtEnd());
        if (request.getSpaceId() != null) {
            query.eq(Image::getSpaceId, request.getSpaceId());
        } else {
            query.isNull(Image::getSpaceId);
        }
        if (Boolean.TRUE.equals(request.getShuffle())) {
            // 打散种子完全由服务端生成并暂存：刷新时换种子重新排队，其余请求复用同一颗，避免翻页重复或漏图。
            long seed = resolveShuffleSeed(viewerId, request.getReshuffle());
            query.last("ORDER BY RAND(" + seed + ")");
        } else {
            query.orderByDesc(Image::getId);
        }
        Page<Image> result = imageMapper.selectPage(new Page<>(request.getPage(), request.getPageSize()), query);
        return new AdminImagePageVo(result.getRecords().stream().map(this::toAdminImageVo).toList(),
                result.getTotal(), request.getPage(), request.getPageSize());
    }

    /**
     * 读取当前管理员的打散种子：刷新时重新随机并暂存，其余请求复用，保证翻页与审核后重新加载的顺序稳定。
     *
     * @param viewerId 当前管理员 ID
     * @param reshuffle 是否重新生成种子
     * @return 可直接用于 RAND 排序的非负种子
     */
    private long resolveShuffleSeed(Long viewerId, Boolean reshuffle) {
        if (Boolean.TRUE.equals(reshuffle)) {
            long seed = ThreadLocalRandom.current().nextLong(Integer.MAX_VALUE);
            shuffleSeeds.put(viewerId, seed);
            return seed;
        }
        // 首次进入或服务重启后没有种子时补一颗，后续请求沿用同一顺序。
        return shuffleSeeds.computeIfAbsent(viewerId,
                key -> ThreadLocalRandom.current().nextLong(Integer.MAX_VALUE));
    }

    /**
     * 按图片条件查询已审核图片，空间名称筛选待接入空间服务。
     *
     * @param viewerId 当前登录用户 ID
     * @param request 已校验的筛选条件与分页参数
     * @return 不含管理字段的用户图片分页结果
     */
    @Override
    public ImagePageVo pageImages(Long viewerId, ImageQueryRequest request) {
        validatePublicGalleryAccess(viewerId, request);
        // 精选（不指定分类）按全局随机种子排序：种子每 30 分钟轮换，窗口内所有用户与翻页共享同一顺序。
        boolean featured = request.getCategory() == null;
        Long featuredSeed = featured ? resolveFeaturedShuffleSeed() : null;
        // 精选与分类的排序都可复现，因此统一允许缓存；其余筛选与深分页仍直接查询数据库。
        boolean cacheable = isGalleryPageCacheable(request);
        if (cacheable) {
            ImagePageVo cached = readGalleryPageCache(request, featuredSeed);
            if (cached != null) {
                log.debug("Gallery page cache hit: category={}, sortBy={}, page={}",
                        request.getCategory(), request.getSortBy(), request.getPage());
                // 收藏态因人而异，缓存只保存公共字段，命中后仍需按当前用户回填。
                fillFavorited(viewerId, cached.getRecords());
                return cached;
            }
        }
        var query = buildPublicImageQuery(request);
        if (featured) {
            query.last("ORDER BY RAND(" + featuredSeed + ")");
        } else if (ImageConstant.GALLERY_SORT_HOTTEST.equals(request.getSortBy())) {
            // 最热按浏览量倒序，浏览量相同时按 ID 倒序，保证同一排序下分页稳定。
            query.orderByDesc(Image::getViewCount).orderByDesc(Image::getId);
        } else {
            query.orderByDesc(Image::getId);
        }
        Page<Image> result = imageMapper.selectPage(new Page<>(request.getPage(), request.getPageSize()), query);
        // 列表只下发卡片渲染字段，说明、标签与原图地址统一由详情接口按权益返回。
        List<ImageVo> records = result.getRecords().stream().map(this::toImageVo).toList();
        ImagePageVo vo = new ImagePageVo(records, result.getTotal(), request.getPage(), request.getPageSize());
        if (cacheable) {
            writeGalleryPageCache(request, vo, featuredSeed);
        }
        // 收藏态因人而异，必须在共享缓存读写之后按当前用户回填，避免串号或污染缓存。
        fillFavorited(viewerId, records);
        return vo;
    }

    /**
     * 读取精选随机种子：Redis 中全局保存一颗种子，首次访问或过期后生成新种子并写入 30 分钟有效期，
     * 同一窗口内所有用户与翻页复用同一颗种子，既保证精选顺序一致，也让精选页可以进入分页缓存。
     *
     * @return 可直接用于 RAND 排序的非负种子
     */
    private long resolveFeaturedShuffleSeed() {
        try {
            String stored = redisTemplate.opsForValue().get(ImageConstant.FEATURED_SEED_KEY);
            if (stored != null) {
                return Long.parseLong(stored);
            }
            long seed = ThreadLocalRandom.current().nextLong(Integer.MAX_VALUE);
            Boolean created = redisTemplate.opsForValue().setIfAbsent(
                    ImageConstant.FEATURED_SEED_KEY, String.valueOf(seed), ImageConstant.FEATURED_SEED_TTL);
            if (Boolean.FALSE.equals(created)) {
                // 并发首访时其他实例已写入种子，读取已生效的那一颗，避免同一窗口内出现两种顺序。
                String current = redisTemplate.opsForValue().get(ImageConstant.FEATURED_SEED_KEY);
                if (current != null) {
                    return Long.parseLong(current);
                }
            }
            return seed;
        } catch (Exception e) {
            // 种子属于排序辅助数据，Redis 异常时退回临时随机，翻页顺序可能不稳定但接口仍可用。
            log.warn("Failed to resolve featured shuffle seed", e);
            return ThreadLocalRandom.current().nextLong(Integer.MAX_VALUE);
        }
    }

    /**
     * 判断公共图库分页请求是否进入缓存：只缓存前几页，且条件仅为分类、排序、页码与页大小；
     * 带名称、标签、格式、VIP 限制或创建时间范围的查询不缓存，避免缓存键数量膨胀。
     *
     * @param request 公共图库查询条件
     * @return 满足缓存范围时为 true
     */
    private boolean isGalleryPageCacheable(ImageQueryRequest request) {
        // 精选与分类使用的排序都可复现（精选为 30 分钟全局种子），因此不再按分类是否为空排除缓存。
        if (request.getPage() == null || request.getPage() > ImageConstant.GALLERY_PAGE_CACHE_MAX_PAGE) {
            return false;
        }
        if (request.getName() != null || request.getFormat() != null
                || request.getVipOnly() != null || request.getCreatedAtStart() != null
                || request.getCreatedAtEnd() != null) {
            return false;
        }
        return request.getTags() == null || request.getTags().isEmpty();
    }

    /**
     * 读取公共图库分页缓存。
     *
     * @param request 公共图库查询条件
     * @param featuredSeed 精选随机种子，非精选时为 null
     * @return 缓存的分页结果；未命中或读取异常时返回 null，由调用方查询数据库
     */
    private ImagePageVo readGalleryPageCache(ImageQueryRequest request, Long featuredSeed) {
        try {
            String json = redisTemplate.opsForValue().get(buildGalleryPageCacheKey(request, featuredSeed));
            return json == null ? null : JSONUtil.toBean(json, ImagePageVo.class);
        } catch (Exception e) {
            // 缓存属于加速手段，读写失败只降级为查询数据库，不影响接口可用性。
            log.warn("Failed to read gallery page cache: category={}, sortBy={}, page={}",
                    request.getCategory(), request.getSortBy(), request.getPage(), e);
            return null;
        }
    }

    /**
     * 写入公共图库分页缓存：正常结果缓存 5 分钟并附加随机抖动，空结果只缓存 10 秒。
     *
     * @param request 公共图库查询条件
     * @param vo 待缓存的分页结果
     * @param featuredSeed 精选随机种子，非精选时为 null
     */
    private void writeGalleryPageCache(ImageQueryRequest request, ImagePageVo vo, Long featuredSeed) {
        try {
            Duration ttl = vo.getRecords().isEmpty()
                    ? ImageConstant.GALLERY_PAGE_CACHE_EMPTY_TTL
                    : ImageConstant.GALLERY_PAGE_CACHE_TTL.plusSeconds(ThreadLocalRandom.current().nextLong(10));
            redisTemplate.opsForValue().set(buildGalleryPageCacheKey(request, featuredSeed), JSONUtil.toJsonStr(vo), ttl);
        } catch (Exception e) {
            log.warn("Failed to write gallery page cache: category={}, sortBy={}, page={}",
                    request.getCategory(), request.getSortBy(), request.getPage(), e);
        }
    }

    /**
     * 生成公共图库分页缓存键：参数按固定顺序拼装后取 MD5，页码、页大小、排序与精选种子参与哈希，
     * 因此每页对应一个独立键，精选换种子后会自动落到新键。
     *
     * @param request 公共图库查询条件
     * @param featuredSeed 精选随机种子，非精选时为 null
     * @return Redis 缓存键
     */
    private String buildGalleryPageCacheKey(ImageQueryRequest request, Long featuredSeed) {
        String canonical = ImageConstant.GALLERY_PAGE_CACHE_VERSION + "|"
                + (request.getCategory() == null ? "ALL" : request.getCategory()) + "|"
                + request.getSortBy() + "|"
                + request.getPageSize() + "|" + request.getPage() + "|"
                + (featuredSeed == null ? "-" : featuredSeed);
        return ImageConstant.GALLERY_PAGE_CACHE_KEY_PREFIX + DigestUtil.md5Hex(canonical);
    }

    /**
     * 分页搜索公共图库：ES 负责候选召回与排序，MySQL 负责回填卡片字段并复核可见性。
     *
     * <p>ES 未启用、检索异常或深分页超出结果窗口时降级为 MySQL 模糊查询；
     * 回填时以数据库状态为准，过滤索引同步延迟期间被删除或驳回的图片。</p>
     *
     * @param viewerId 当前登录用户 ID
     * @param request 关键词、筛选条件与分页参数
     * @return 图片分页结果
     */
    @Override
    public ImagePageVo pageSearchImages(Long viewerId, ImageSearchRequest request) {
        validatePublicGalleryAccess(viewerId, request);
        ImageSearchHits hits = imageSearchService.searchImageIds(request);
        if (hits == null) {
            log.info("Image keyword search fell back to MySQL: viewerId={}, page={}",
                    viewerId, request.getPage());
            Page<Image> fallback = imageMapper.selectPage(
                    new Page<>(request.getPage(), request.getPageSize()), buildSearchFallbackQuery(request));
            List<ImageVo> records = fallback.getRecords().stream().map(this::toImageVo).toList();
            fillFavorited(viewerId, records);
            return new ImagePageVo(records, fallback.getTotal(), request.getPage(), request.getPageSize());
        }
        List<ImageVo> records = fillImageVos(hits.getIds());
        fillFavorited(viewerId, records);
        return new ImagePageVo(records, hits.getTotal(), request.getPage(), request.getPageSize());
    }

    /**
     * 按当前登录用户批量回填本页卡片的收藏态，一次覆盖索引 IN 查询完成，未命中保持 false。
     *
     * @param viewerId 当前登录用户 ID
     * @param records 本页卡片列表
     */
    private void fillFavorited(Long viewerId, List<ImageVo> records) {
        if (records.isEmpty()) {
            return;
        }
        Set<Long> favoritedIds = favoriteService.findFavoritedImageIds(viewerId,
                records.stream().map(ImageVo::getId).toList());
        if (favoritedIds.isEmpty()) {
            return;
        }
        for (ImageVo record : records) {
            if (favoritedIds.contains(record.getId())) {
                record.setFavorited(true);
            }
        }
    }

    /**
     * 校验公共图库查询的登录态与时间范围。
     * 空间图片默认私有，公共图库查询固定只召回无所属空间的图片，因此不再接受空间名称筛选。
     *
     * @param viewerId 当前登录用户 ID
     * @param request 查询条件
     */
    private void validatePublicGalleryAccess(Long viewerId, ImageQueryRequest request) {
        ThrowUtils.throwIf(viewerId == null || viewerId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        validateCreatedAtRange(request.getCreatedAtStart(), request.getCreatedAtEnd());
        UserAccount viewer = userService.findAccountForAuthentication(viewerId);
        ThrowUtils.throwIf(viewer == null || !UserConstant.STATUS_ACTIVE.equals(viewer.getStatus()),
                ErrorCode.INVALID_ACCESS_TOKEN);
    }

    /**
     * 按候选 ID 从 MySQL 回填列表卡片，并保持 ES 返回的顺序。
     *
     * @param ids ES 返回的候选图片 ID，已按相关度或创建时间排序
     * @return 通过可见性复核的卡片列表
     */
    private List<ImageVo> fillImageVos(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, Image> imageById = new HashMap<>(ids.size());
        for (Image image : imageMapper.selectBatchIds(ids)) {
            imageById.put(image.getId(), image);
        }
        List<ImageVo> records = new ArrayList<>(ids.size());
        Set<Long> seenIds = new HashSet<>(ids.size());
        for (Long id : ids) {
            if (!seenIds.add(id)) {
                continue;
            }
            Image image = imageById.get(id);
            if (image == null) {
                continue;
            }
            // 索引同步存在延迟，回填时以数据库状态为准；公共图库不为上传者放行未通过审核或空间私有的图片。
            boolean visible = image.getAuditStatus() != null
                    && image.getAuditStatus() == ImageConstant.AUDIT_STATUS_APPROVED
                    && image.getSpaceId() == null;
            if (!visible) {
                continue;
            }
            records.add(toImageVo(image));
        }
        return records;
    }

    /**
     * 构建公共图库的基础筛选条件，普通查询与关键词降级共用。
     *
     * @param request 已校验的查询条件
     * @return 条件构造器，排序由调用方追加
     */
    private LambdaQueryWrapper<Image> buildPublicImageQuery(ImageQueryRequest request) {
        // 空间图片默认私有，公共图库只召回无所属空间的图片；VIP 仅限制原图下载，不影响列表可见性。
        LambdaQueryWrapper<Image> query = Wrappers.<Image>lambdaQuery()
                .isNull(Image::getSpaceId)
                .eq(Image::getAuditStatus, ImageConstant.AUDIT_STATUS_APPROVED)
                .eq(request.getVipOnly() != null, Image::getVipOnly, request.getVipOnly())
                .apply(request.getCategory() != null, "JSON_CONTAINS(categories, JSON_QUOTE({0}))",
                        request.getCategory())
                .eq(request.getFormat() != null, Image::getFormat, request.getFormat())
                .apply(request.getName() != null, "name LIKE {0} ESCAPE '!'", containsPattern(request.getName()))
                .ge(request.getCreatedAtStart() != null, Image::getCreatedAt, request.getCreatedAtStart())
                .le(request.getCreatedAtEnd() != null, Image::getCreatedAt, request.getCreatedAtEnd());
        // 标签按 JSON 数组元素精确匹配，参数绑定同时支持引号、反斜线等特殊字符。
        for (String tag : normalizeTags(request.getTags())) {
            query.apply("JSON_CONTAINS(tags, JSON_QUOTE({0}))", tag);
        }
        return query;
    }

    /**
     * 构建关键词搜索的 MySQL 降级条件：在名称、说明与标签内做包含匹配。
     *
     * @param request 包含非空关键词的搜索条件
     * @return 带排序的条件构造器
     */
    private LambdaQueryWrapper<Image> buildSearchFallbackQuery(ImageSearchRequest request) {
        LambdaQueryWrapper<Image> query = buildPublicImageQuery(request);
        String keywordPattern = containsPattern(request.getKeyword());
        String tagPattern = "%" + request.getKeyword() + "%";
        query.and(wrapper -> wrapper
                .apply("name LIKE {0} ESCAPE '!'", keywordPattern)
                .or().apply("description LIKE {0} ESCAPE '!'", keywordPattern)
                .or().apply("JSON_SEARCH(tags, 'one', {0}) IS NOT NULL", tagPattern));
        if (ImageConstant.SEARCH_SORT_LATEST.equals(request.getSort())) {
            query.orderByDesc(Image::getCreatedAt).orderByDesc(Image::getId);
        } else {
            query.orderByDesc(Image::getId);
        }
        return query;
    }

    /**
     * 读取单张图片详情，按当前用户可见范围与下载权益组装响应。
     * 已审核图片对所有有效登录用户可见；未审核或未通过仅上传者本人可见。
     * 无下载权益时不返回原图地址，仅返回限宽预览地址。
     *
     * @param viewerId 当前登录用户 ID
     * @param id 目标图片 ID
     * @return 图片详情，未找到或无权查看时抛出 4040
     */
    @Override
    public ImageDetailVo getImageDetail(Long viewerId, Long id) {
        ThrowUtils.throwIf(viewerId == null || viewerId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(id == null || id <= 0, ErrorCode.VALIDATION_FAILED);
        Image image = imageMapper.selectById(id);
        // 空间图片仅空间所有者与成员可见，非成员统一按资源不存在处理，避免泄漏空间内容。
        if (image != null && image.getSpaceId() != null) {
            spaceService.requireVisibleSpace(viewerId, image.getSpaceId());
        }
        boolean owner = image != null && Objects.equals(image.getUploaderId(), viewerId);
        // 未通过审核的图片只对上传者开放，避免通过 ID 探测待审核内容。
        boolean approved = image != null && image.getAuditStatus() != null
                && image.getAuditStatus() == ImageConstant.AUDIT_STATUS_APPROVED;
        ThrowUtils.throwIf(!approved && !owner, ErrorCode.RESOURCE_NOT_FOUND);
        UserAccount viewer = userService.findAccountForAuthentication(viewerId);
        ThrowUtils.throwIf(viewer == null || !UserConstant.STATUS_ACTIVE.equals(viewer.getStatus()),
                ErrorCode.INVALID_ACCESS_TOKEN);
        // 上传者本人始终可以下载自己的图片；其余用户下载 VIP 图片需要有效 VIP 权益或管理员身份。
        boolean vipLimited = image.getVipOnly() != null && image.getVipOnly() != ImageConstant.VIP_ONLY_DISABLED;
        boolean downloadable = owner || !vipLimited || hasVipAccess(viewer);
        // 仅公共图库可见（已过审）图片计入浏览量，空间私有图片与上传者查看待审核图片均不计数。
        if (approved && image.getSpaceId() == null) {
            recordViewCount(id);
        }
        ImageDetailVo vo = new ImageDetailVo();
        BeanUtil.copyProperties(image, vo, CopyOptions.create().setIgnoreNullValue(true));
        vo.setTags(normalizeTags(image.getTags()));
        // 详情页优先使用上传时已存储的压缩图（WebP），避免每次访问触发数据万象实时转码；
        // 历史数据缺少压缩图时回退到限宽预览地址，保证展示地址始终可用。
        vo.setPreviewUrl(StringUtils.hasText(image.getThumbnailObjectKey())
                ? cosUtil.getObjectUrl(image.getThumbnailObjectKey())
                : cosUtil.getPreviewUrl(image.getOriginalObjectKey(), ImageConstant.PREVIEW_MAX_WIDTH));
        vo.setOriginalUrl(downloadable ? cosUtil.getObjectUrl(image.getOriginalObjectKey()) : null);
        vo.setDownloadable(downloadable);
        // 空间图片返回归属与当前用户的可写标记，供详情页决定是否展示编辑、删除入口。
        if (image.getSpaceId() != null) {
            vo.setSpaceId(image.getSpaceId());
            vo.setEditable(UserConstant.ROLE_ADMIN.equals(viewer.getPlatformRole())
                    || spaceService.canWriteSpace(viewerId, image.getSpaceId()));
        }
        if (image.getUploaderId() != null) {
            userService.findPublicAccountsByIds(List.of(image.getUploaderId())).stream().findFirst()
                    .ifPresent(uploader -> vo.setUploader(new ImageUploaderVo(uploader.getId(),
                            uploader.getDisplayName(), uploader.getAvatarUrl())));
        }
        return vo;
    }

    /**
     * 分页查询与目标图片相关的已审核图片。
     * 优先使用 ES 检索出的候选列表，ES 不可用时回落到 MySQL 标签重叠查询；分页只在候选列表上切片，
     * 保证同一缓存周期内各页顺序稳定，回填时以数据库为准再做一次可见性过滤。
     *
     * @param viewerId 当前登录用户 ID
     * @param id 目标图片 ID
     * @param page 页码，从 1 开始
     * @param pageSize 每页条数，取值范围为 1 到 {@code ImageConstant.RELATED_IMAGE_PAGE_SIZE_MAX}
     * @return 相关图片分页结果
     */
    @Override
    public RelatedImagePageVo getRelatedImages(Long viewerId, Long id, int page, int pageSize) {
        ThrowUtils.throwIf(viewerId == null || viewerId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(id == null || id <= 0, ErrorCode.VALIDATION_FAILED);
        ThrowUtils.throwIf(page < 1, ErrorCode.VALIDATION_FAILED, "页码不合法");
        ThrowUtils.throwIf(pageSize <= 0 || pageSize > ImageConstant.RELATED_IMAGE_PAGE_SIZE_MAX,
                ErrorCode.VALIDATION_FAILED, "相关图片数量不合法");
        Image source = imageMapper.selectById(id);
        // 空间图片不进入公共检索索引，相关推荐直接返回空列表，仅校验当前用户可查看该空间。
        if (source != null && source.getSpaceId() != null) {
            spaceService.requireVisibleSpace(viewerId, source.getSpaceId());
            return new RelatedImagePageVo(List.of(), page, pageSize, false);
        }
        boolean owner = source != null && Objects.equals(source.getUploaderId(), viewerId);
        boolean approved = source != null && source.getAuditStatus() != null
                && source.getAuditStatus() == ImageConstant.AUDIT_STATUS_APPROVED;
        // 目标图片不可见时按资源不存在处理，避免通过 ID 探测待审核内容。
        ThrowUtils.throwIf(!approved && !owner, ErrorCode.RESOURCE_NOT_FOUND);

        int start = (page - 1) * pageSize;
        if (start >= ImageConstant.RELATED_IMAGE_TOTAL_MAX) {
            return new RelatedImagePageVo(List.of(), page, pageSize, false);
        }
        List<Long> candidateIds = imageSearchService.findRelatedImageIds(source);
        if (candidateIds.isEmpty()) {
            List<String> tags = normalizeTags(source.getTags());
            if (!tags.isEmpty()) {
                // 一次性取满总上限，分页只在其上切片，避免每页重复查询数据库。
                candidateIds = imageMapper.selectRelatedIdsByTags(id, tags, ImageConstant.RELATED_IMAGE_TOTAL_MAX);
            }
        }
        int candidateLimit = Math.min(candidateIds.size(), ImageConstant.RELATED_IMAGE_TOTAL_MAX);
        if (start >= candidateLimit) {
            return new RelatedImagePageVo(List.of(), page, pageSize, false);
        }
        List<Long> pageIds = candidateIds.subList(start, Math.min(start + pageSize, candidateLimit));
        Map<Long, Image> imageById = new HashMap<>(pageIds.size());
        for (Image image : imageMapper.selectBatchIds(pageIds)) {
            imageById.put(image.getId(), image);
        }
        List<ImageVo> related = new ArrayList<>(pageIds.size());
        Set<Long> seenIds = new HashSet<>(pageIds.size());
        for (Long candidateId : pageIds) {
            if (!seenIds.add(candidateId)) {
                continue;
            }
            Image image = imageById.get(candidateId);
            if (image == null) {
                continue;
            }
            // 索引同步存在延迟，回填时以数据库状态为准，过滤已被删除或驳回的图片。
            boolean visible = image.getAuditStatus() != null
                    && image.getAuditStatus() == ImageConstant.AUDIT_STATUS_APPROVED;
            if (!visible && !Objects.equals(image.getUploaderId(), viewerId)) {
                continue;
            }
            related.add(toImageVo(image));
        }
        boolean hasMore = start + pageSize < candidateLimit;
        return new RelatedImagePageVo(related, page, pageSize, hasMore);
    }

    /**
     * 将图片实体投影为公共图库列表卡片字段，避免说明、标签与原图地址进入列表响应。
     *
     * @param image 图片实体
     * @return 仅含列表渲染字段的卡片信息
     */
    private ImageVo toImageVo(Image image) {
        ImageVo vo = new ImageVo();
        vo.setId(image.getId());
        vo.setName(image.getName());
        vo.setCategories(image.getCategories());
        vo.setThumbnailUrl(StringUtils.hasText(image.getThumbnailObjectKey())
                ? cosUtil.getObjectUrl(image.getThumbnailObjectKey())
                : null);
        vo.setWidth(image.getWidth());
        vo.setHeight(image.getHeight());
        vo.setVipOnly(image.getVipOnly());
        return vo;
    }

    /**
     * 判断用户是否具备 VIP 图片下载权益，管理员默认具备，VIP 在到期当天仍可下载。
     *
     * @param viewer 已通过登录校验的用户账号
     * @return 可下载 VIP 图片时为 true
     */
    private boolean hasVipAccess(UserAccount viewer) {
        return UserConstant.ROLE_ADMIN.equals(viewer.getPlatformRole())
                || (UserConstant.ROLE_VIP.equals(viewer.getPlatformRole()) && viewer.getVipExpiresAt() != null
                && !viewer.getVipExpiresAt().isBefore(LocalDate.now()));
    }

    /**
     * 分页查询空间内图片，仅空间所有者与成员可查看，返回卡片渲染字段。
     *
     * @param viewerId 当前登录用户 ID
     * @param request 目标空间与分页参数
     * @return 空间内图片分页结果
     */
    @Override
    public ImagePageVo pageSpaceImages(Long viewerId, SpaceImageQueryRequest request) {
        ThrowUtils.throwIf(viewerId == null || viewerId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(request == null || request.getSpaceId() == null, ErrorCode.VALIDATION_FAILED);
        // 空间内图片默认私有，非成员按空间不存在处理，避免泄漏空间内容。
        spaceService.requireVisibleSpace(viewerId, request.getSpaceId());
        if (StringUtils.hasText(request.getColor())) {
            return pageSpaceImagesByColor(request);
        }
        var query = Wrappers.<Image>lambdaQuery()
                .eq(Image::getSpaceId, request.getSpaceId())
                .eq(Image::getAuditStatus, ImageConstant.AUDIT_STATUS_APPROVED)
                .orderByDesc(Image::getId);
        Page<Image> result = imageMapper.selectPage(new Page<>(request.getPage(), request.getPageSize()), query);
        List<ImageVo> records = result.getRecords().stream().map(this::toImageVo).toList();
        return new ImagePageVo(records, result.getTotal(), request.getPage(), request.getPageSize());
    }

    /**
     * 按数据万象主色调筛选空间图片。
     *
     * <p>先按空间条件加载已建立颜色索引的候选图片，再在内存中按色相圆环距离过滤与排序，
     * 最后按分页下标回表取完整图片信息，保证同一页内按颜色接近程度排列。</p>
     *
     * @param request 含目标空间、颜色与容差的分页请求
     * @return 按色相接近程度排序的分页结果
     */
    private ImagePageVo pageSpaceImagesByColor(SpaceImageQueryRequest request) {
        int queryColor = ImageColorUtil.parseHexColor(request.getColor());
        double hueThreshold = request.getTolerance() * ImageConstant.COLOR_HUE_DEGREES_PER_TOLERANCE;
        List<ImageColorRow> candidates = imageMapper.selectSpaceColorCandidates(
                request.getSpaceId(), ImageConstant.SPACE_COLOR_CANDIDATE_LIMIT);
        List<ColorMatch> matches = new ArrayList<>();
        for (ImageColorRow candidate : candidates) {
            Double distance = ImageColorUtil.matchDistance(candidate.getMainColor(), queryColor, hueThreshold);
            if (distance != null) {
                matches.add(new ColorMatch(candidate.getId(), distance));
            }
        }
        // 颜色越接近越靠前，同距离按图片 ID 倒序，保证分页顺序稳定。
        matches.sort(Comparator.comparingDouble(ColorMatch::distance)
                .thenComparing(ColorMatch::id, Comparator.reverseOrder()));
        int total = matches.size();
        int page = request.getPage();
        int pageSize = request.getPageSize();
        int from = (page - 1) * pageSize;
        if (from >= total) {
            return new ImagePageVo(List.of(), total, page, pageSize);
        }
        List<Long> ids = matches.subList(from, Math.min(from + pageSize, total)).stream()
                .map(ColorMatch::id)
                .toList();
        Map<Long, Image> images = imageMapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(Image::getId, image -> image));
        List<ImageVo> records = ids.stream()
                .map(images::get)
                .filter(Objects::nonNull)
                .map(this::toImageVo)
                .toList();
        return new ImagePageVo(records, total, page, pageSize);
    }

    /** 颜色筛选命中的图片 ID 与色相差，用于排序与分页切片。 */
    private record ColorMatch(Long id, double distance) {
    }

    /**
     * 分页查询当前用户自己上传的图片，审核状态与审核信息仅对本人可见。
     *
     * @param ownerId 当前登录用户 ID，同时作为上传者筛选条件
     * @param request 名称、分类、审核状态与分页参数
     * @return 图片信息列表、本人图片总数与分页参数
     */
    @Override
    public MyImagePageVo pageMyImages(Long ownerId, MyImageQueryRequest request) {
        ThrowUtils.throwIf(ownerId == null || ownerId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(request == null, ErrorCode.VALIDATION_FAILED);
        var query = Wrappers.<Image>lambdaQuery()
                .eq(Image::getUploaderId, ownerId)
                .eq(request.getSpaceId() != null, Image::getSpaceId, request.getSpaceId())
                .eq(request.getAuditStatus() != null, Image::getAuditStatus, request.getAuditStatus())
                .apply(request.getCategory() != null, "JSON_CONTAINS(categories, JSON_QUOTE({0}))",
                        request.getCategory())
                .apply(request.getName() != null, "name LIKE {0} ESCAPE '!'", containsPattern(request.getName()))
                .orderByDesc(Image::getId);
        Page<Image> result = imageMapper.selectPage(new Page<>(request.getPage(), request.getPageSize()), query);
        // 复用地址组装逻辑，再投影到包含审核状态的本人物图片字段白名单。
        List<MyImageVo> records = result.getRecords().stream()
                .map(image -> BeanUtil.copyProperties(toAdminImageVo(image), MyImageVo.class)).toList();
        return new MyImagePageVo(records, result.getTotal(), request.getPage(), request.getPageSize());
    }

    /**
     * 校验管理员和用户查询共用的包含式创建时间范围。
     *
     * @param start 可选的本地时间下限
     * @param end 可选的本地时间上限
     */
    private static void validateCreatedAtRange(LocalDateTime start, LocalDateTime end) {
        ThrowUtils.throwIf(start != null && end != null && start.isAfter(end),
                ErrorCode.VALIDATION_FAILED, "创建时间下限不能晚于上限");
    }

    /**
     * 局部更新元数据，提供上传 URL 时同时替换图片，管理员编辑刷新 edit_time。
     *
     * @param operatorId 已通过管理员鉴权的当前用户 ID
     * @param request 携带目标图片 ID 与可更新字段，省略或 null 表示保留
     */
    @Override
    public void updateByAdmin(Long operatorId, AdminImageUpdateRequest request) {
        ThrowUtils.throwIf(operatorId == null || operatorId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        Long id = request == null ? null : request.getId();
        ThrowUtils.throwIf(id == null || id <= 0, ErrorCode.VALIDATION_FAILED);
        // 空字符串清空说明、空数组清空标签或分类，均属于有效更新；目标 ID 不计入可更新字段。
        ThrowUtils.throwIf(BeanUtil.isEmpty(request, "id") && request.getCategories() == null,
                ErrorCode.VALIDATION_FAILED, "至少提交一个可更新字段");
        Image existing = imageMapper.selectById(id);
        ThrowUtils.throwIf(existing == null, ErrorCode.RESOURCE_NOT_FOUND);
        Image update = new Image();
        update.setId(id);
        BeanUtil.copyProperties(request, update,
                CopyOptions.create().ignoreNullValue().setIgnoreProperties("tags", "imageUrl", "imageMeta"));
        // 图片归属空间只在上传创建时确定，编辑接口不允许迁移归属，避免绕过空间权限与容量校验。
        update.setSpaceId(null);
        // 仅校验本次提交的名称，未提交时保持数据库原值。
        if (request.getName() != null) {
            ImageNameUtil.validate(request.getName());
        }
        if (request.getTags() != null) {
            update.setTags(normalizeTags(request.getTags()));
        }
        if (request.getCategories() != null) {
            update.setCategories(normalizeCategories(request.getCategories()));
        }
        boolean replaced = request.getImageUrl() != null;
        if (replaced) {
            ThrowUtils.throwIf(!StringUtils.hasText(request.getImageUrl()), ErrorCode.VALIDATION_FAILED);
            BeanUtil.copyProperties(resolveUploadedImage(request.getImageUrl(), request.getImageMeta()), update);
        } else {
            ThrowUtils.throwIf(request.getImageMeta() != null, ErrorCode.VALIDATION_FAILED,
                    "提交图片属性时必须同时提交图片 URL");
        }
        // 替换原图后主色调随之变化，未携带时清空旧值，避免颜色筛选命中已更换的图片。
        Integer mainColor = replaced && request.getImageMeta() != null
                ? ImageColorUtil.parseAve(request.getImageMeta().getAve()) : null;
        // 管理员修改后自动通过并记录审核信息；同一条 SQL 保存数据并用数据库当前本地时间刷新编辑时间。
        Image audit = buildAuditSnapshot(operatorId, true);
        var updateWrapper = Wrappers.<Image>lambdaUpdate()
                .eq(Image::getId, id)
                .setSql("edit_time = CURRENT_TIMESTAMP(3)")
                .set(replaced, Image::getMainColor, mainColor)
                .set(Image::getAuditStatus, audit.getAuditStatus())
                .set(Image::getAuditMessage, audit.getAuditMessage())
                .set(Image::getAuditorId, audit.getAuditorId())
                .set(Image::getAuditTime, audit.getAuditTime());
        if (existing.getSpaceId() != null && replaced) {
            // 空间图片替换原图时按大小差额调整空间容量，与图片更新保持同一事务。
            Long spaceId = existing.getSpaceId();
            long oldBytes = existing.getFileSize() == null ? 0L : existing.getFileSize();
            long newBytes = update.getFileSize() == null ? 0L : update.getFileSize();
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                spaceService.adjustCapacityForReplace(spaceId, oldBytes, newBytes);
                ThrowUtils.throwIf(imageMapper.update(update, updateWrapper) != 1, ErrorCode.RESOURCE_NOT_FOUND);
            });
        } else {
            ThrowUtils.throwIf(imageMapper.update(update, updateWrapper) != 1, ErrorCode.RESOURCE_NOT_FOUND);
        }
        log.info("Admin updated image: operatorId={}, imageId={}", operatorId, id);
        // 管理员编辑后自动通过审核，写库成功后同步索引；空间图片由消费端回查后自动移出索引。
        imageSearchService.publishIndexSync(id);
    }

    /**
     * 局部更新本人上传的图片，可选地通过上传 URL 替换图片，保存后图片回到待审核。
     *
     * @param operatorId 当前登录用户 ID，同时用于校验图片归属
     * @param request 携带目标图片 ID 与可更新字段，省略或 null 表示保留
     */
    @Override
    public void updateByUser(Long operatorId, UserImageUpdateRequest request) {
        ThrowUtils.throwIf(operatorId == null || operatorId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        Long id = request == null ? null : request.getId();
        ThrowUtils.throwIf(id == null || id <= 0, ErrorCode.VALIDATION_FAILED);
        // 空字符串清空说明、空数组清空标签或分类，均属于有效更新；目标 ID 不计入可更新字段。
        ThrowUtils.throwIf(BeanUtil.isEmpty(request, "id") && request.getCategories() == null,
                ErrorCode.VALIDATION_FAILED, "至少提交一个可更新字段");
        Image existing = imageMapper.selectById(id);
        ThrowUtils.throwIf(existing == null, ErrorCode.RESOURCE_NOT_FOUND);
        boolean spaceImage = existing.getSpaceId() != null;
        if (spaceImage) {
            // 空间图片由所有者与编辑者共同管理，不再限制必须是上传者本人。
            spaceService.requireWritableSpace(operatorId, existing.getSpaceId());
        } else {
            ThrowUtils.throwIf(!operatorId.equals(existing.getUploaderId()), ErrorCode.ACCESS_DENIED,
                    "只能修改自己上传的图片");
        }
        Image update = new Image();
        update.setId(id);
        BeanUtil.copyProperties(request, update, CopyOptions.create().ignoreNullValue()
                .setIgnoreProperties("tags", "imageUrl", "imageMeta", "signature"));
        // 仅校验本次提交的名称，未提交时保持数据库原值。
        if (request.getName() != null) {
            ImageNameUtil.validate(request.getName());
        }
        if (request.getTags() != null) {
            update.setTags(normalizeTags(request.getTags()));
        }
        if (request.getCategories() != null) {
            update.setCategories(normalizeCategories(request.getCategories()));
        }
        boolean replaced = request.getImageUrl() != null;
        if (replaced) {
            ThrowUtils.throwIf(!StringUtils.hasText(request.getImageUrl()), ErrorCode.VALIDATION_FAILED);
            // 用户替换图片必须携带上传签名，只有管理员入口信任直传的 URL。
            ThrowUtils.throwIf(!StringUtils.hasText(request.getSignature()), ErrorCode.VALIDATION_FAILED,
                    "替换图片时必须提交上传签名");
            imageUploadSignature.verify(operatorId, request.getImageUrl(), request.getImageMeta(),
                    request.getSignature());
            BeanUtil.copyProperties(resolveUploadedImage(request.getImageUrl(), request.getImageMeta()), update);
        } else {
            ThrowUtils.throwIf(request.getImageMeta() != null || StringUtils.hasText(request.getSignature()),
                    ErrorCode.VALIDATION_FAILED, "提交图片属性或上传签名时必须同时提交图片 URL");
        }
        // 替换原图后主色调随之变化，未携带时清空旧值，避免颜色筛选命中已更换的图片。
        Integer mainColor = replaced && request.getImageMeta() != null
                ? ImageColorUtil.parseAve(request.getImageMeta().getAve()) : null;
        // 空间内图片保持免审核状态，编辑后仍只在空间内可见，不进入公共审核队列。
        if (spaceImage) {
            Long spaceId = existing.getSpaceId();
            long oldBytes = existing.getFileSize() == null ? 0L : existing.getFileSize();
            long newBytes = replaced ? (update.getFileSize() == null ? 0L : update.getFileSize()) : oldBytes;
            var updateWrapper = Wrappers.<Image>lambdaUpdate()
                    .eq(Image::getId, id)
                    .setSql("edit_time = CURRENT_TIMESTAMP(3)")
                    .set(replaced, Image::getMainColor, mainColor);
            if (replaced) {
                // 替换原图时按大小差额调整空间容量，与图片更新保持同一事务。
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    spaceService.adjustCapacityForReplace(spaceId, oldBytes, newBytes);
                    ThrowUtils.throwIf(imageMapper.update(update, updateWrapper) != 1,
                            ErrorCode.RESOURCE_NOT_FOUND);
                });
            } else {
                ThrowUtils.throwIf(imageMapper.update(update, updateWrapper) != 1, ErrorCode.RESOURCE_NOT_FOUND);
            }
            log.info("User updated space image: operatorId={}, imageId={}, spaceId={}",
                    operatorId, id, spaceId);
            return;
        }
        // 公共图片编辑后重新进入待审核，审核信息、审核人和审核时间显式置空；更新条件同时校验图片归属。
        Image audit = buildAuditSnapshot(operatorId, false);
        int updated = imageMapper.update(update, Wrappers.<Image>lambdaUpdate()
                .eq(Image::getId, id)
                .eq(Image::getUploaderId, operatorId)
                .setSql("edit_time = CURRENT_TIMESTAMP(3)")
                .set(replaced, Image::getMainColor, mainColor)
                .set(Image::getAuditStatus, audit.getAuditStatus())
                .set(Image::getAuditMessage, audit.getAuditMessage())
                .set(Image::getAuditorId, audit.getAuditorId())
                .set(Image::getAuditTime, audit.getAuditTime()));
        ThrowUtils.throwIf(updated != 1, ErrorCode.RESOURCE_NOT_FOUND);
        log.info("User updated image: operatorId={}, imageId={}", operatorId, id);
        // 用户编辑后图片回到待审核，消费端会据此从索引中移除。
        imageSearchService.publishIndexSync(id);
    }

    /**
     * 删除本人上传的图片，先按归属校验再逻辑删除，避免越权删除他人图片。
     *
     * @param operatorId 当前登录用户 ID，同时用于校验图片归属
     * @param id 目标图片 ID
     */
    @Override
    public void deleteByUser(Long operatorId, Long id) {
        ThrowUtils.throwIf(operatorId == null || operatorId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(id == null || id <= 0, ErrorCode.VALIDATION_FAILED);
        Image existing = imageMapper.selectById(id);
        ThrowUtils.throwIf(existing == null, ErrorCode.RESOURCE_NOT_FOUND);
        if (existing.getSpaceId() != null) {
            // 空间图片由所有者与编辑者共同管理，删除后需在同一事务内释放空间容量。
            spaceService.requireWritableSpace(operatorId, existing.getSpaceId());
            Long spaceId = existing.getSpaceId();
            long bytes = existing.getFileSize() == null ? 0L : existing.getFileSize();
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                ThrowUtils.throwIf(imageMapper.deleteById(id) == 0, ErrorCode.RESOURCE_NOT_FOUND);
                spaceService.releaseCapacity(spaceId, bytes);
            });
            log.info("User deleted space image: operatorId={}, imageId={}, spaceId={}", operatorId, id, spaceId);
            imageSearchService.publishIndexSync(id);
            return;
        }
        ThrowUtils.throwIf(!operatorId.equals(existing.getUploaderId()), ErrorCode.ACCESS_DENIED,
                "只能删除自己上传的图片");
        // 逻辑删除沿用全局配置，单条更新使用自动提交。
        int deleted = imageMapper.deleteById(id);
        ThrowUtils.throwIf(deleted == 0, ErrorCode.RESOURCE_NOT_FOUND);
        log.info("User deleted image: operatorId={}, imageId={}", operatorId, id);
        imageSearchService.publishIndexSync(id);
    }

    /**
     * 解析原图 URL 并合并上传响应回传的图片属性，保存图片时不再访问对象存储。
     * URL 校验归属并推导对象键，创建入口已对上传属性完成签名校验。
     *
     * @param imageUrl 上传接口返回的原图 URL
     * @param meta 上传接口随 URL 返回的图片属性
     * @return 包含对象键和图片属性的上传信息
     */
    private ImageUploadVo resolveUploadedImage(String imageUrl, ImageUploadMetaRequest meta) {
        ImageUploadVo uploaded = cosManager.parseUploadedImageUrl(imageUrl);
        ThrowUtils.throwIf(meta == null, ErrorCode.VALIDATION_FAILED, "缺少图片属性，请重新调用上传接口");
        uploaded.setWidth(meta.getWidth());
        uploaded.setHeight(meta.getHeight());
        uploaded.setFormat(meta.getFormat());
        uploaded.setFileSize(meta.getFileSize());
        // 原始文件名可省略，缺失时回退为对象键中的文件名。
        uploaded.setOriginalFilename(StringUtils.hasText(meta.getOriginalFilename())
                ? meta.getOriginalFilename() : StringUtils.getFilename(uploaded.getOriginalObjectKey()));
        return uploaded;
    }

    /**
     * 审核图片，以提交前读到的审核状态作为条件更新，避免多位管理员同时审核时互相覆盖。
     *
     * @param auditorId 已通过管理员鉴权的审核人 ID
     * @param request 目标图片 ID、审核结论、提交前审核状态和审核信息
     */
    @Override
    public void auditByAdmin(Long auditorId, AdminImageAuditRequest request) {
        ThrowUtils.throwIf(auditorId == null || auditorId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(request == null, ErrorCode.VALIDATION_FAILED);
        Long id = request.getId();
        Integer auditStatus = request.getAuditStatus();
        Integer expectedAuditStatus = request.getExpectedAuditStatus();
        ThrowUtils.throwIf(id == null || id <= 0, ErrorCode.VALIDATION_FAILED);
        ThrowUtils.throwIf(auditStatus == null
                        || (auditStatus != ImageConstant.AUDIT_STATUS_APPROVED
                        && auditStatus != ImageConstant.AUDIT_STATUS_REJECTED),
                ErrorCode.VALIDATION_FAILED, "审核结论只能是通过或不通过");
        ThrowUtils.throwIf(expectedAuditStatus == null || expectedAuditStatus < 0 || expectedAuditStatus > 2,
                ErrorCode.VALIDATION_FAILED, "提交前审核状态不合法");
        String auditMessage = StringUtils.hasText(request.getAuditMessage())
                ? request.getAuditMessage().strip() : null;
        ThrowUtils.throwIf(auditStatus == ImageConstant.AUDIT_STATUS_REJECTED && auditMessage == null,
                ErrorCode.VALIDATION_FAILED, "审核不通过时必须填写审核信息");
        // 通过时清空历史审核信息，避免驳回原因残留；逻辑删除条件由 MyBatis-Plus 自动追加。
        // 以提交前读到的审核状态作为更新条件，状态已被他人改变时更新不到任何行。
        LocalDateTime auditTime = LocalDateTime.now().truncatedTo(ChronoUnit.MILLIS);
        int updated = imageMapper.update(Wrappers.<Image>lambdaUpdate()
                .eq(Image::getId, id)
                .eq(Image::getAuditStatus, expectedAuditStatus)
                .set(Image::getAuditStatus, auditStatus)
                .set(Image::getAuditMessage,
                        auditStatus == ImageConstant.AUDIT_STATUS_APPROVED ? null : auditMessage)
                .set(Image::getAuditorId, auditorId)
                .set(Image::getAuditTime, auditTime));
        if (updated != 1) {
            // 更新未命中时区分「记录不存在或已删除」与「已被其他管理员处理」，前端据此刷新队列。
            Image current = imageMapper.selectById(id);
            ThrowUtils.throwIf(current == null, ErrorCode.RESOURCE_NOT_FOUND);
            log.warn("Audit conflict: auditorId={}, imageId={}, expectedAuditStatus={}, currentAuditStatus={}",
                    auditorId, id, expectedAuditStatus, current.getAuditStatus());
            ThrowUtils.throwException(ErrorCode.CONFLICT, "该图片已被审核，或被其他管理员处理，请刷新后重试");
        }
        log.info("Admin audited image: auditorId={}, imageId={}, auditStatus={}", auditorId, id, auditStatus);
        // 审核结果决定图片是否可见，通过时写入索引，不通过时由消费端删除文档。
        imageSearchService.publishIndexSync(id);
    }

    /**
     * 批量读取多个用户各自最新审核通过的图片压缩图地址。
     *
     * @param uploaderIds 图片上传者 ID 集合
     * @param limitPerUser 每个用户最多返回的图片数量
     * @return 用户 ID 到按创建时间倒序的长期压缩图地址的映射
     */
    @Override
    public Map<Long, List<String>> listLatestApprovedThumbnailUrls(Collection<Long> uploaderIds, int limitPerUser) {
        ThrowUtils.throwIf(limitPerUser <= 0, ErrorCode.VALIDATION_FAILED);
        if (uploaderIds == null || uploaderIds.isEmpty()) {
            return Map.of();
        }
        // 数据库按用户分组各取最新若干张，Java 侧只负责拼接长期地址并按用户归类。
        List<UploaderThumbnailRow> rows = imageMapper.selectLatestApprovedThumbnails(uploaderIds, limitPerUser);
        Map<Long, List<String>> result = new HashMap<>();
        for (UploaderThumbnailRow row : rows) {
            result.computeIfAbsent(row.getUploaderId(), key -> new ArrayList<>())
                    .add(cosUtil.getObjectUrl(row.getThumbnailObjectKey()));
        }
        return result;
    }

    /**
     * 查询给定来源地址中已经导入且未逻辑删除的图片地址，供批量导入去重使用。
     *
     * @param sourceUrls 候选来源地址集合
     * @return 已存在的来源地址集合，入参为空时返回空集合
     */
    @Override
    public Set<String> findImportedSourceUrls(Collection<String> sourceUrls) {
        if (sourceUrls == null || sourceUrls.isEmpty()) {
            return Set.of();
        }
        // 逻辑删除条件由 MyBatis-Plus 自动追加，已删除图片不阻止重新导入。
        List<Image> rows = imageMapper.selectList(Wrappers.<Image>lambdaQuery()
                .select(Image::getSourceUrl)
                .in(Image::getSourceUrl, sourceUrls));
        return rows.stream()
                .map(Image::getSourceUrl)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    /**
     * 将对象键补全为前端可直接访问的长期地址，并组装管理视角详情。
     *
     * @param image 已读出的图片实体
     * @return 包含完整图片地址和审核信息的详情
     */
    private AdminImageVo toAdminImageVo(Image image) {
        AdminImageVo vo = new AdminImageVo();
        // 同名字段及本地日期时间直接拷贝，图片地址按对象键拼接长期访问地址。
        BeanUtil.copyProperties(image, vo, CopyOptions.create().setIgnoreNullValue(true));
        vo.setOriginalUrl(cosUtil.getObjectUrl(image.getOriginalObjectKey()));
        vo.setThumbnailUrl(StringUtils.hasText(image.getThumbnailObjectKey())
                ? cosUtil.getObjectUrl(image.getThumbnailObjectKey())
                : null);
        return vo;
    }

    /**
     * 规整分类数组：去空白、去重、限制数量，并校验元素属于分类闭集或兜底「其它」。
     * 提交 null 或空列表时返回只含「其它」的列表，保证数据库分类列始终非空。
     *
     * @param categories 调用方提交的分类列表，可为空
     * @return 可直接写入 JSON 列的分类列表
     */
    private static List<String> normalizeCategories(List<String> categories) {
        if (categories == null) {
            return List.of(ImageConstant.CATEGORY_OTHER);
        }
        List<String> normalized = categories.stream()
                .filter(Objects::nonNull)
                .map(String::strip)
                .filter(StringUtils::hasText)
                .distinct()
                .limit(ImageConstant.CATEGORY_MAX_COUNT)
                .toList();
        for (String category : normalized) {
            ThrowUtils.throwIf(!ImageConstant.GALLERY_CATEGORIES.contains(category)
                            && !ImageConstant.CATEGORY_OTHER.equals(category),
                    ErrorCode.VALIDATION_FAILED, "图片分类不在允许范围内");
        }
        return normalized.isEmpty() ? List.of(ImageConstant.CATEGORY_OTHER) : normalized;
    }

    /**
     * 去除标签首尾空白、过滤空标签并去重，无标签时返回空列表。
     *
     * @param tags 调用方提交的标签列表，可为空
     * @return 可直接写入 JSON 列的标签列表
     */
    private static List<String> normalizeTags(List<String> tags) {
        if (tags == null) {
            return List.of();
        }
        return tags.stream()
                .filter(Objects::nonNull)
                .map(String::strip)
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
    }

    /**
     * 将名称或分类片段转换为字面包含匹配参数，转义 SQL LIKE 的特殊字符。
     *
     * @param value 已规整的搜索片段，为 null 时表示未指定条件
     * @return 包含前后通配符的转义参数，未指定条件时返回 null
     */
    private static String containsPattern(String value) {
        return value == null ? null : "%" + value.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    /**
     * 记录一次公共图片详情浏览，将增量累加到 Redis 分片 ZSET，等待定时任务刷入数据库。
     * Redis 异常时仅告警并丢弃本次计数，不影响详情接口返回。
     *
     * @param imageId 目标图片 ID
     */
    private void recordViewCount(Long imageId) {
        try {
            redisTemplate.opsForZSet().incrementScore(viewDeltaKey(imageId), imageId.toString(), 1);
        } catch (Exception e) {
            log.warn("Failed to record view count: imageId={}", imageId, e);
        }
    }

    /**
     * 消费 Redis 分片 ZSET 中暂存的浏览量增量并批量刷入 image 表。
     * 通过分布式锁保证多实例下同一轮仅一个实例执行；在数量与时间双重预算内循环消费，
     * 批量 UPDATE 失败时中止本轮，增量留待下一轮重试；软删图片被 SQL 条件跳过，增量视为已消费。
     */
    @Override
    public void flushViewCountDeltas() {
        String token = UUID.randomUUID().toString();
        Boolean locked = redisTemplate.opsForValue().setIfAbsent(VIEW_FLUSH_LOCK_KEY, token, LOCK_TTL);
        if (!Boolean.TRUE.equals(locked)) {
            // 锁被其他实例持有时本轮直接跳过，下一轮触发时再竞争。
            return;
        }
        long deadline = System.nanoTime() + TIME_BUDGET.toNanos();
        long processedImages = 0;
        long flushedViews = 0;
        try {
            for (int slot = 0; slot < VIEW_DELTA_SLOT_COUNT; slot++) {
                String key = VIEW_DELTA_KEY_PREFIX + slot;
                while (processedImages < MAX_IMAGES_PER_ROUND && System.nanoTime() < deadline) {
                    List<ViewCountDelta> batch = pollDeltas(key, BATCH_SIZE);
                    if (batch.isEmpty()) {
                        break;
                    }
                    imageMapper.batchIncreaseViewCount(batch);
                    consumeDeltas(key, batch);
                    processedImages += batch.size();
                    flushedViews += batch.stream().mapToLong(ViewCountDelta::getDelta).sum();
                }
            }
            warnBacklogIfExceeded();
            if (processedImages > 0) {
                log.info("Flushed view count deltas: images={}, views={}", processedImages, flushedViews);
            }
        } catch (Exception e) {
            // 批量刷库或扣减失败时剩余增量保留在 ZSET，下一轮重新消费；浏览量宁可重复累计不可丢失。
            log.error("Failed to flush view count deltas: processedImages={}", processedImages, e);
        } finally {
            releaseFlushLock(token);
        }
    }

    /**
     * 读取一个分片中累计增量最大的若干图片，返回图片 ID 与当前累计增量的列表。
     *
     * @param key 分片 ZSET 键
     * @param count 最多读取的成员数量
     * @return 图片 ID 与对应增量的列表，分片为空时返回空列表
     */
    private List<ViewCountDelta> pollDeltas(String key, long count) {
        Set<ZSetOperations.TypedTuple<String>> tuples =
                redisTemplate.opsForZSet().reverseRangeWithScores(key, 0, count - 1);
        if (tuples == null || tuples.isEmpty()) {
            return List.of();
        }
        List<ViewCountDelta> deltas = new ArrayList<>(tuples.size());
        for (ZSetOperations.TypedTuple<String> tuple : tuples) {
            String member = tuple.getValue();
            Double score = tuple.getScore();
            if (member != null && score != null && score >= 1) {
                deltas.add(new ViewCountDelta(Long.parseLong(member), score.longValue()));
            }
        }
        return deltas;
    }

    /**
     * 原子扣减已刷入数据库的增量，防止读取到删除间隙内新到达的增量被整条移除。
     *
     * @param key 分片 ZSET 键
     * @param batch 已成功刷库的图片增量列表
     */
    private void consumeDeltas(String key, List<ViewCountDelta> batch) {
        List<String> args = new ArrayList<>(batch.size() * 2);
        for (ViewCountDelta delta : batch) {
            args.add(delta.getId().toString());
            args.add(Long.toString(delta.getDelta()));
        }
        redisTemplate.execute(CONSUME_DELTAS_SCRIPT, List.of(key), args.toArray());
    }

    /**
     * 比对令牌释放刷库分布式锁，锁已过期或被其他实例持有时不做任何操作。
     *
     * @param token 抢锁时生成的唯一令牌
     */
    private void releaseFlushLock(String token) {
        try {
            redisTemplate.execute(RELEASE_LOCK_SCRIPT, List.of(VIEW_FLUSH_LOCK_KEY), token);
        } catch (Exception e) {
            // 锁有 TTL 兜底自动过期，释放失败无需特殊处理。
            log.warn("Failed to release view count flush lock, will expire by TTL", e);
        }
    }

    /**
     * 各分片剩余积压超过阈值时输出告警日志，提示消费速度追不上浏览写入速度。
     */
    private void warnBacklogIfExceeded() {
        long backlog = 0;
        for (int slot = 0; slot < VIEW_DELTA_SLOT_COUNT; slot++) {
            Long size = redisTemplate.opsForZSet().zCard(VIEW_DELTA_KEY_PREFIX + slot);
            if (size != null) {
                backlog += size;
            }
        }
        if (backlog > BACKLOG_WARN_THRESHOLD) {
            log.warn("View count delta backlog exceeds threshold: backlog={}, threshold={}",
                    backlog, BACKLOG_WARN_THRESHOLD);
        }
    }

    /**
     * 计算图片所属的浏览量增量分片键。
     *
     * @param imageId 图片 ID
     * @return 分片 ZSET 键
     */
    private static String viewDeltaKey(Long imageId) {
        return VIEW_DELTA_KEY_PREFIX + Math.floorMod(imageId, VIEW_DELTA_SLOT_COUNT);
    }

    /**
     * 加载资源目录中的 Redis Lua 脚本，脚本缺失时中止类初始化。
     *
     * @param location classpath 下的脚本位置
     * @return 返回整数的 Redis 脚本
     */
    private static RedisScript<Long> loadScript(String location) {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource(location));
        script.setResultType(Long.class);
        script.afterPropertiesSet();
        return script;
    }
}
