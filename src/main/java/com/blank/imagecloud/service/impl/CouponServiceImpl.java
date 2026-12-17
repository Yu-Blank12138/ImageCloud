package com.blank.imagecloud.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.bean.copier.CopyOptions;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.blank.imagecloud.common.ThrowUtils;
import com.blank.imagecloud.config.CouponQueueConfig;
import com.blank.imagecloud.constant.CouponConstant;
import com.blank.imagecloud.constant.CouponScope;
import com.blank.imagecloud.constant.CouponStatus;
import com.blank.imagecloud.constant.CouponType;
import com.blank.imagecloud.constant.CouponValidType;
import com.blank.imagecloud.exception.ErrorCode;
import com.blank.imagecloud.mapper.CouponMapper;
import com.blank.imagecloud.models.dto.PageRequest;
import com.blank.imagecloud.models.dto.coupon.AdminCouponCreateRequest;
import com.blank.imagecloud.models.dto.coupon.AdminCouponQueryRequest;
import com.blank.imagecloud.models.dto.coupon.AdminCouponUpdateRequest;
import com.blank.imagecloud.models.dto.coupon.CouponOfferQueryRequest;
import com.blank.imagecloud.models.dto.coupon.MyCouponQueryRequest;
import com.blank.imagecloud.models.dto.other.CouponClaimMessage;
import com.blank.imagecloud.models.dto.other.UserCouponCountRow;
import com.blank.imagecloud.models.entity.Coupon;
import com.blank.imagecloud.models.entity.CouponClaim;
import com.blank.imagecloud.models.entity.UserCoupon;
import com.blank.imagecloud.models.vo.coupon.AdminCouponPageVo;
import com.blank.imagecloud.models.vo.coupon.CouponClaimResultVo;
import com.blank.imagecloud.models.vo.coupon.CouponClaimVo;
import com.blank.imagecloud.models.vo.coupon.CouponOfferPageVo;
import com.blank.imagecloud.models.vo.coupon.CouponOfferVo;
import com.blank.imagecloud.models.vo.coupon.CouponVo;
import com.blank.imagecloud.models.vo.coupon.MyCouponPageVo;
import com.blank.imagecloud.models.vo.coupon.MyCouponVo;
import com.blank.imagecloud.service.CouponService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 实现优惠券模板的维护与计数操作。
 * 枚举闭集与字段互斥规则在此校验，数据库只负责数值、日期与计数不变量。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CouponServiceImpl implements CouponService {

    private static final DefaultRedisScript<String> CLAIM = script("coupon-claim.lua", String.class);
    private static final DefaultRedisScript<Long> FINISH = script("coupon-rollback.lua", Long.class);

    /** 用户券状态：未使用。 */
    private static final String USER_COUPON_STATUS_UNUSED = "UNUSED";

    /** 用户券状态：已过期。 */
    private static final String USER_COUPON_STATUS_EXPIRED = "EXPIRED";

    /** 我的优惠券支持的状态筛选值，与 user_coupon.status 的取值一致。 */
    private static final List<String> USER_COUPON_STATUS_FILTERS = List.of("UNUSED", "USED", "EXPIRED");

    /** 模板已逻辑删除时展示的券名称兜底文案。 */
    private static final String ARCHIVED_COUPON_NAME = "已下架的优惠券";

    private final CouponMapper couponMapper;
    private final StringRedisTemplate redis;
    private final RabbitTemplate rabbit;
    private final ObjectMapper objectMapper;

    /**
     * 发布优惠券模板，先补齐服务端字段再执行校验，券码重复时按冲突处理。
     *
     * @param operatorId 创建人管理员用户 ID
     * @param request 券码、名称、优惠规则与有效期
     * @return 创建后的模板详情
     */
    @Override
    public CouponVo createByAdmin(Long operatorId, AdminCouponCreateRequest request) {
        ThrowUtils.throwIf(request == null, ErrorCode.INVALID_REQUEST);
        ThrowUtils.throwIf(operatorId == null, ErrorCode.INVALID_REQUEST, "创建人不能为空");
        Coupon coupon = new Coupon();
        BeanUtil.copyProperties(request, coupon);
        // 主键与计数由服务端接管，避免调用方写入自定义值破坏计数不变量；逻辑删除标记交由数据库默认值
        coupon.setId(null);
        coupon.setIssuedCount(0);
        coupon.setUsedCount(0);
        coupon.setCreatedBy(operatorId);
        if (!StringUtils.hasText(coupon.getStatus())) {
            coupon.setStatus(CouponStatus.DRAFT.name());
        }
        validateCoupon(coupon);
        try {
            couponMapper.insert(coupon);
        } catch (DuplicateKeyException e) {
            ThrowUtils.throwException(ErrorCode.CONFLICT, "券码已存在");
        }
        log.info("发布优惠券模板成功，couponId={}, code={}, operatorId={}",
                coupon.getId(), coupon.getCode(), operatorId);
        Coupon saved = requireCoupon(coupon.getId());
        if (!CouponStatus.DRAFT.name().equals(saved.getStatus())) {
            refreshActivity(saved.getId(), null);
        }
        return toVo(saved);
    }

    /**
     * 修改优惠券模板，只更新本次提交的非空字段，券码与计数列不参与更新。
     * 校验基于「数据库现有值 + 本次提交值」的合并结果，避免部分提交被误判为缺少必填字段。
     *
     * @param request 目标模板 ID 与需要修改的字段
     */
    @Override
    public void updateByAdmin(AdminCouponUpdateRequest request) {
        ThrowUtils.throwIf(request == null || request.getId() == null, ErrorCode.INVALID_REQUEST);
        Coupon existing = requireCoupon(request.getId());
        Coupon patch = new Coupon();
        BeanUtil.copyProperties(request, patch);
        Coupon merged = new Coupon();
        BeanUtil.copyProperties(existing, merged);
        BeanUtil.copyProperties(patch, merged, CopyOptions.create().ignoreNullValue());
        // 仅在本次提交切换了模式时清理另一模式的专属字段；未切换时保留原值参与校验，可拦截错配提交
        if (patch.getCouponType() != null) {
            clearOtherCouponTypeFields(merged);
        }
        if (patch.getValidType() != null) {
            clearOtherValidTypeFields(merged);
        }
        validateCoupon(merged);
        // 发行总量不允许低于已领取数量，否则会触发数据库计数约束
        ThrowUtils.throwIf(merged.getTotalCount() >= 0 && merged.getTotalCount() < existing.getIssuedCount(),
                ErrorCode.CONFLICT, "发行总量不能小于已领取数量");
        // 活动期间冻结库存和时间规则，避免已受理请求按新的限领条件发券。
        ThrowUtils.throwIf(CouponStatus.ACTIVE.name().equals(existing.getStatus())
                        && (!Objects.equals(existing.getTotalCount(), merged.getTotalCount())
                        || !Objects.equals(existing.getPerUserLimit(), merged.getPerUserLimit())
                        || !Objects.equals(existing.getClaimStartTime(), merged.getClaimStartTime())
                        || !Objects.equals(existing.getClaimEndTime(), merged.getClaimEndTime())
                        || !Objects.equals(existing.getValidType(), merged.getValidType())
                        || !Objects.equals(existing.getValidFrom(), merged.getValidFrom())
                        || !Objects.equals(existing.getValidTo(), merged.getValidTo())
                        || !Objects.equals(existing.getValidDays(), merged.getValidDays())),
                ErrorCode.CONFLICT, "请先停用活动并等待发券完成，再调整领取或有效期规则");
        String token = pauseActivity(existing);
        try {
            int rows = couponMapper.update(null, buildEditableUpdateWrapper(patch)
                    .eq(Coupon::getStatus, existing.getStatus()));
            ThrowUtils.throwIf(rows == 0, ErrorCode.CONFLICT, "模板状态已变化，请刷新后重试");
        } finally {
            if (token != null || !CouponStatus.DRAFT.name().equals(merged.getStatus())) {
                refreshActivity(existing.getId(), token);
            }
        }
        log.info("修改优惠券模板成功，couponId={}, code={}", request.getId(), existing.getCode());
    }

    /**
     * 逻辑删除优惠券模板，已领取的券是否继续可用由券实例决定。
     *
     * @param couponId 目标模板 ID
     */
    @Override
    public void deleteByAdmin(Long couponId) {
        Coupon existing = requireCoupon(couponId);
        String token = pauseActivity(existing);
        try {
            couponMapper.deleteById(couponId);
        } finally {
            if (token != null) {
                refreshActivity(couponId, token);
            }
        }
        log.info("逻辑删除优惠券模板，couponId={}, code={}", couponId, existing.getCode());
    }

    /**
     * 按主键查询优惠券模板详情，逻辑删除的记录视为不存在。
     *
     * @param couponId 目标模板 ID
     * @return 优惠券模板详情
     */
    @Override
    public CouponVo getAdminCoupon(Long couponId) {
        return toVo(requireCoupon(couponId));
    }

    /**
     * 按条件分页查询优惠券模板，券码与名称按字面包含匹配，其余条件精确匹配。
     *
     * @param request 筛选条件与分页参数
     * @return 按模板 ID 倒序的分页结果
     */
    @Override
    public AdminCouponPageVo pageAdminCoupons(AdminCouponQueryRequest request) {
        ThrowUtils.throwIf(request == null, ErrorCode.INVALID_REQUEST);
        ThrowUtils.throwIf(request.getCreatedAtStart() != null && request.getCreatedAtEnd() != null
                        && request.getCreatedAtStart().isAfter(request.getCreatedAtEnd()),
                ErrorCode.VALIDATION_FAILED, "创建时间下限不能晚于上限");
        var query = Wrappers.<Coupon>lambdaQuery()
                .eq(request.getId() != null, Coupon::getId, request.getId())
                .eq(request.getCouponType() != null, Coupon::getCouponType, request.getCouponType())
                .eq(request.getApplyScope() != null, Coupon::getApplyScope, request.getApplyScope())
                .eq(request.getStatus() != null, Coupon::getStatus, request.getStatus())
                // 券码与名称为字面包含匹配，显式转义下划线与百分号，避免被当作通配符
                .apply(request.getCode() != null, "code LIKE {0} ESCAPE '!'", containsPattern(request.getCode()))
                .apply(request.getName() != null, "name LIKE {0} ESCAPE '!'", containsPattern(request.getName()))
                .ge(request.getCreatedAtStart() != null, Coupon::getCreatedAt, request.getCreatedAtStart())
                .le(request.getCreatedAtEnd() != null, Coupon::getCreatedAt, request.getCreatedAtEnd())
                .orderByDesc(Coupon::getId);
        Page<Coupon> result = couponMapper.selectPage(
                new Page<>(request.getPage(), request.getPageSize()), query);
        return new AdminCouponPageVo(result.getRecords().stream().map(this::toVo).toList(),
                result.getTotal(), request.getPage(), request.getPageSize());
    }

    /**
     * 查询活动信息及本人已占用名额。
     *
     * @param couponId 模板 ID
     * @param userId 登录用户 ID
     * @return 活动详情
     */
    @Override
    public CouponClaimVo getActivity(Long couponId, Long userId) {
        return decode(executeActivity(couponId, keys(couponId), "detail", userId.toString()), CouponClaimVo.class);
    }

    /**
     * 分页查询领券中心当前可领取的优惠券模板。
     * 可领取范围固定为生效中、处于领取窗口且有效期未结束的模板，剩余数量取缓存库存，缓存不可用时回退数据库计数。
     *
     * @param userId 登录用户 ID，用于统计本人已领取数量
     * @param request 分页参数
     * @return 按模板 ID 倒序的分页结果
     */
    @Override
    public CouponOfferPageVo pageOffers(Long userId, CouponOfferQueryRequest request) {
        ThrowUtils.throwIf(request == null, ErrorCode.VALIDATION_FAILED);
        validatePage(request);
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = LocalDate.now();
        // 领取窗口为空表示不设限制；固定有效期券按天判断，领取后生效券不限制 valid_to
        var query = Wrappers.<Coupon>lambdaQuery()
                .eq(Coupon::getStatus, CouponStatus.ACTIVE.name())
                .and(w -> w.isNull(Coupon::getClaimStartTime).or().le(Coupon::getClaimStartTime, now))
                .and(w -> w.isNull(Coupon::getClaimEndTime).or().ge(Coupon::getClaimEndTime, now))
                .and(w -> w.ne(Coupon::getValidType, CouponValidType.FIXED.name())
                        .or(nested -> nested.eq(Coupon::getValidType, CouponValidType.FIXED.name())
                                .ge(Coupon::getValidTo, today)))
                .orderByDesc(Coupon::getId);
        Page<Coupon> page = couponMapper.selectPage(new Page<>(request.getPage(), request.getPageSize()), query);
        List<Coupon> coupons = page.getRecords();
        List<Long> couponIds = coupons.stream().map(Coupon::getId).toList();
        Map<Long, Integer> stocks = readRemainingStocks(couponIds);
        Map<Long, Integer> claimedCounts = new HashMap<>();
        if (!couponIds.isEmpty()) {
            // 本页模板一次分组统计，避免逐条查询用户券
            for (UserCouponCountRow row : couponMapper.selectUserCouponCounts(userId, couponIds)) {
                claimedCounts.put(row.getCouponId(), row.getClaimedCount());
            }
        }
        List<CouponOfferVo> records = new ArrayList<>(coupons.size());
        for (Coupon coupon : coupons) {
            CouponOfferVo vo = new CouponOfferVo();
            BeanUtil.copyProperties(coupon, vo);
            vo.setRemainingCount(resolveRemaining(coupon, stocks.get(coupon.getId())));
            vo.setMyClaimedCount(claimedCounts.getOrDefault(coupon.getId(), 0));
            records.add(vo);
        }
        log.info("Coupon offers queried, userId={}, page={}, pageSize={}, records={}",
                userId, request.getPage(), request.getPageSize(), records.size());
        return new CouponOfferPageVo(records, page.getTotal(), request.getPage(), request.getPageSize());
    }

    /**
     * 分页查询本人已领取的优惠券，归属用户只能来自登录态。
     * 状态语义在 SQL 内合成，模板信息按本页模板 ID 批量回填，模板已删除时使用兜底名称。
     *
     * @param userId 登录用户 ID，禁止取客户端入参
     * @param request 状态筛选与分页参数
     * @return 按用户券 ID 倒序的分页结果
     */
    @Override
    public MyCouponPageVo pageMyCoupons(Long userId, MyCouponQueryRequest request) {
        ThrowUtils.throwIf(userId == null, ErrorCode.AUTHENTICATION_REQUIRED);
        ThrowUtils.throwIf(request == null, ErrorCode.VALIDATION_FAILED);
        validatePage(request);
        String status = request.getStatus();
        ThrowUtils.throwIf(status != null && !USER_COUPON_STATUS_FILTERS.contains(status),
                ErrorCode.VALIDATION_FAILED, "券状态仅支持 UNUSED、USED、EXPIRED");
        LocalDate today = LocalDate.now();
        Page<UserCoupon> page = couponMapper.selectMyCoupons(
                new Page<>(request.getPage(), request.getPageSize()), userId, status, today);
        List<UserCoupon> coupons = page.getRecords();
        List<Long> couponIds = coupons.stream().map(UserCoupon::getCouponId).distinct().toList();
        Map<Long, Coupon> templates = new HashMap<>();
        if (!couponIds.isEmpty()) {
            // 逻辑删除的模板查不到，对应券实例只保留实例自身字段
            for (Coupon coupon : couponMapper.selectBatchIds(couponIds)) {
                templates.put(coupon.getId(), coupon);
            }
        }
        List<MyCouponVo> records = new ArrayList<>(coupons.size());
        for (UserCoupon coupon : coupons) {
            MyCouponVo vo = new MyCouponVo();
            vo.setId(coupon.getId());
            vo.setCouponId(coupon.getCouponId());
            vo.setValidFrom(coupon.getValidFrom());
            vo.setValidTo(coupon.getValidTo());
            vo.setClaimedAt(coupon.getClaimedAt());
            vo.setUsedAt(coupon.getUsedAt());
            vo.setStatus(resolveUserCouponStatus(coupon, today));
            Coupon template = templates.get(coupon.getCouponId());
            vo.setName(template == null ? ARCHIVED_COUPON_NAME : template.getName());
            if (template != null) {
                vo.setCouponType(template.getCouponType());
                vo.setDiscountAmountCents(template.getDiscountAmountCents());
                vo.setDiscountPercent(template.getDiscountPercent());
                vo.setMaxDiscountCents(template.getMaxDiscountCents());
                vo.setMinOrderCents(template.getMinOrderCents());
                vo.setApplyScope(template.getApplyScope());
            }
            records.add(vo);
        }
        log.info("My coupons queried, userId={}, status={}, page={}, pageSize={}, records={}",
                userId, status, request.getPage(), request.getPageSize(), records.size());
        return new MyCouponPageVo(records, page.getTotal(), request.getPage(), request.getPageSize());
    }

    /**
     * 校验分页参数，页码从 1 开始且单页不超过通用上限。
     *
     * @param request 携带分页参数的查询请求
     */
    private static void validatePage(PageRequest request) {
        ThrowUtils.throwIf(request.getPage() == null || request.getPage() < 1
                        || request.getPageSize() == null || request.getPageSize() < 1
                        || request.getPageSize() > PageRequest.MAX_PAGE_SIZE,
                ErrorCode.VALIDATION_FAILED, "分页参数不合法");
    }

    /**
     * 批量读取模板的缓存库存，读取失败时返回空映射，由调用方回退到数据库计数。
     *
     * @param couponIds 本页模板 ID
     * @return 模板 ID 到缓存库存的映射，未预热的模板不在其中
     */
    private Map<Long, Integer> readRemainingStocks(List<Long> couponIds) {
        if (couponIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Integer> stocks = new HashMap<>();
        try {
            List<String> values = redis.opsForValue().multiGet(couponIds.stream()
                    .map(CouponServiceImpl::stockKey).toList());
            for (int i = 0; values != null && i < values.size() && i < couponIds.size(); i++) {
                String value = values.get(i);
                if (value == null) {
                    continue;
                }
                try {
                    stocks.put(couponIds.get(i), Integer.valueOf(value));
                } catch (NumberFormatException ex) {
                    log.warn("Coupon stock value is not a number, couponId={}", couponIds.get(i));
                }
            }
        } catch (DataAccessException ex) {
            // 查询接口不因缓存故障失败，库存回退到数据库计数
            log.warn("Coupon stock unavailable, reason={}", ex.getClass().getSimpleName());
            return Map.of();
        }
        return stocks;
    }

    /**
     * 计算前台展示的剩余可领数量，缓存库存已扣除在途预占。
     *
     * @param coupon 当前模板
     * @param cached 缓存中的库存，为空表示未预热或缓存不可用
     * @return 剩余可领数量，-1 表示不限量
     */
    private static int resolveRemaining(Coupon coupon, Integer cached) {
        if (coupon.getTotalCount() == CouponConstant.UNLIMITED) {
            return CouponConstant.UNLIMITED;
        }
        if (cached != null) {
            return cached;
        }
        return coupon.getTotalCount() - coupon.getIssuedCount();
    }

    /**
     * 合成用户券的展示状态，未使用但已过有效期的券按已过期展示。
     *
     * @param coupon 用户券实例
     * @param today 当前日期
     * @return UNUSED、USED 或 EXPIRED
     */
    private static String resolveUserCouponStatus(UserCoupon coupon, LocalDate today) {
        if (USER_COUPON_STATUS_UNUSED.equals(coupon.getStatus())
                && coupon.getValidTo() != null && coupon.getValidTo().isBefore(today)) {
            return USER_COUPON_STATUS_EXPIRED;
        }
        return coupon.getStatus();
    }

    /**
     * 拼出抢券脚本使用的库存键，复用统一的键顺序，索引 1 固定为库存键。
     *
     * @param couponId 优惠券模板 ID
     * @return 库存键全名
     */
    private static String stockKey(Long couponId) {
        return keys(couponId).get(1);
    }

    /**
     * 原子预占库存并提交异步发券任务。
     *
     * @param couponId 模板 ID
     * @param userId 登录用户 ID
     * @param requestId 本次领取的幂等标识
     * @return 受理状态或原领取结果
     */
    @Override
    public CouponClaimResultVo claim(Long couponId, Long userId, String requestId) {
        CouponClaim claim = new CouponClaim();
        claim.setId(IdWorker.getId());
        claim.setCouponId(couponId);
        claim.setUserId(userId);
        claim.setRequestId(requestId);
        claim.setRequestedAt(LocalDateTime.now().withNano(0));
        claim.setStatus(CouponClaim.Status.CONFIRMING);
        String result = executeActivity(couponId, keys(couponId, "rate:" + userId), "claim", userId.toString(),
                userId + ":" + requestId, encode(claim));
        if (!"NEW".equals(result)) {
            return toResult(decode(result, CouponClaim.class));
        }
        log.info("Coupon reserved, couponId={}, claimId={}, userId={}", couponId, claim.getId(), userId);
        return toResult(publish(claim, CouponQueueConfig.CLAIM));
    }

    /**
     * 查询本人在指定活动下的领取请求。
     *
     * @param couponId 模板 ID
     * @param userId 登录用户 ID
     * @param requestId 本次领取的幂等标识
     * @return 发券进度及结果
     */
    @Override
    public CouponClaimResultVo getClaimResult(Long couponId, Long userId, String requestId) {
        String result = execute(keys(couponId, "lookup:" + userId), "result", userId.toString(), userId + ":" + requestId);
        if (!"LOOKUP".equals(result)) {
            return toResult(decode(result, CouponClaim.class));
        }
        // 活动清理后仍允许本人查询历史领取结果，缓存缺失时的查询已由脚本限流。
        CouponClaimMessage key = new CouponClaimMessage(null, requestId, couponId, userId, null);
        List<CouponClaim> found = couponMapper.selectClaims(couponId, List.of(key));
        ThrowUtils.throwIf(found.isEmpty(), ErrorCode.RESOURCE_NOT_FOUND, "领取记录不存在");
        return toResult(found.get(0));
    }

    /**
     * 只向调用者返回领取状态和用户券编号，进行中的请求建议稍后查询。
     *
     * @param claim 预占记录或数据库终态
     * @return 领取结果
     */
    private static CouponClaimResultVo toResult(CouponClaim claim) {
        boolean waiting = claim.getStatus() == CouponClaim.Status.CONFIRMING || claim.getStatus() == CouponClaim.Status.PENDING;
        return new CouponClaimResultVo(claim.getId(), claim.getStatus().name(), waiting ? 1000 : null,
                claim.getUserCouponId(), claim.getFailReason());
    }

    /**
     * 从原始预占还原消息，首次投递和补投使用相同的领取标识与时间。
     *
     * @param claim Redis 中的领取记录
     * @return 发券消息
     */
    private static CouponClaimMessage toMessage(CouponClaim claim) {
        return new CouponClaimMessage(claim.getId(), claim.getRequestId(), claim.getCouponId(),
                claim.getUserId(), claim.getRequestedAt());
    }

    /**
     * 发送持久化消息并核对确认和退回通知；投递结果不确定时保留预占，交给巡检补偿。
     *
     * @param claim 原预占记录
     * @param route 主队列或延迟队列的路由键
     * @return 已确认的状态或仍待确认的原记录
     */
    private CouponClaim publish(CouponClaim claim, String route) {
        CorrelationData correlation = new CorrelationData();
        var message = MessageBuilder.withBody(encode(toMessage(claim)).getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .setMessageId(claim.getId().toString()).build();
        try {
            rabbit.send(CouponQueueConfig.EXCHANGE, route, message, correlation);
            // 请求线程只短暂等待；确认迟到仍可推进状态，定时补投无需逐条阻塞调度线程。
            var confirmed = correlation.getFuture().thenApply(confirmation -> {
                if (!confirmation.isAck() || correlation.getReturned() != null) {
                    log.warn("Coupon publish not routed or rejected, claimId={}", claim.getId());
                    return claim;
                }
                String result = execute(keys(claim.getCouponId()), "confirm", claim.getUserId().toString(),
                        claim.getUserId() + ":" + claim.getRequestId(), claim.getId().toString());
                return decode(result, CouponClaim.class);
            }).exceptionally(ex -> {
                log.warn("Coupon confirmation pending reconciliation, claimId={}, reason={}",
                        claim.getId(), ex.getClass().getSimpleName());
                return claim;
            });
            if (CouponQueueConfig.CLAIM.equals(route)) {
                return confirmed.get(100, TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("Coupon confirm interrupted, claimId={}", claim.getId());
        } catch (AmqpException ex) {
            // 补投遇到连接故障即停止本轮，避免同一批次反复等待重连。
            if (CouponQueueConfig.RETRY.equals(route)) {
                throw ex;
            }
            log.warn("Coupon broker unavailable, claimId={}", claim.getId());
        } catch (ExecutionException | TimeoutException ex) {
            log.warn("Coupon publish awaiting reconciliation, claimId={}, reason={}",
                    claim.getId(), ex.getClass().getSimpleName());
        }
        return claim;
    }

    /**
     * 按模板分批发券，重复消息复用原结果。
     *
     * @param couponId 当前批次的模板 ID
     * @param messages 同一模板的领取消息
     * @return 数据库已提交的领取终态
     */
    @Override
    // 将模板库存、用户券和领取终态一起提交，任一写入失败都回滚，避免已计数却未发券。
    @Transactional
    public List<CouponClaim> issueClaims(Long couponId, List<CouponClaimMessage> messages) {
        // 首次读取先锁模板，确保同模板的其他批次提交后，本批才建立查询快照和分配序号。
        Coupon coupon = couponMapper.selectOne(Wrappers.<Coupon>lambdaQuery()
                .eq(Coupon::getId, couponId).last("FOR UPDATE"));
        List<CouponClaim> completed = couponMapper.selectClaims(couponId, messages);
        Set<String> seen = new HashSet<>();
        completed.forEach(item -> seen.add(item.getUserId() + ":" + item.getRequestId()));
        List<Long> users = messages.stream().map(CouponClaimMessage::getUserId).distinct().toList();
        Map<Long, Integer> counts = new HashMap<>();
        for (UserCoupon row : couponMapper.selectClaimNumbers(couponId, users)) {
            counts.put(row.getUserId(), row.getClaimNo());
        }

        List<CouponClaim> fresh = new ArrayList<>();
        List<UserCoupon> issued = new ArrayList<>();
        for (CouponClaimMessage message : messages) {
            String field = message.getUserId() + ":" + message.getRequestId();
            if (!seen.add(field)) {
                continue;
            }
            CouponClaim claim = new CouponClaim();
            claim.setId(message.getClaimId());
            claim.setCouponId(couponId);
            claim.setUserId(message.getUserId());
            claim.setRequestId(message.getRequestId());
            claim.setRequestedAt(message.getClaimedAt());
            int count = counts.getOrDefault(message.getUserId(), 0);
            ErrorCode failure = checkEligibility(coupon, message.getClaimedAt(), count, issued.size());
            if (failure != null) {
                claim.setStatus(CouponClaim.Status.FAILED);
                claim.setFailReason(failure.getMessage());
            } else {
                UserCoupon instance = createInstance(coupon, message, count + 1);
                issued.add(instance);
                counts.put(message.getUserId(), count + 1);
                claim.setUserCouponId(instance.getId());
                claim.setStatus(CouponClaim.Status.SUCCESS);
            }
            fresh.add(claim);
        }
        if (!issued.isEmpty()) {
            ThrowUtils.throwIf(couponMapper.tryClaim(couponId, issued.size()) != 1,
                    ErrorCode.CONFLICT, "发券时库存状态发生变化");
            couponMapper.insertUserCoupons(issued);
        }
        if (!fresh.isEmpty()) {
            couponMapper.insertClaims(fresh);
        }
        completed.addAll(fresh);
        return completed;
    }

    /**
     * 在模板行锁内复核领取资格，以原始预占时间判断窗口和固定到期日。
     *
     * @param coupon 锁定的模板，删除后为空
     * @param at 服务端预占时间
     * @param count 用户历次领取及本批已领数量
     * @param batchIssued 本批已分配的新增券数
     * @return 拒绝原因，空表示允许发放
     */
    private static ErrorCode checkEligibility(Coupon coupon, LocalDateTime at, int count, int batchIssued) {
        if (coupon == null || !CouponStatus.ACTIVE.name().equals(coupon.getStatus())) {
            return ErrorCode.COUPON_ENDED;
        }
        if (coupon.getClaimStartTime() != null && at.isBefore(coupon.getClaimStartTime())) {
            return ErrorCode.COUPON_NOT_STARTED;
        }
        if ((coupon.getClaimEndTime() != null && at.isAfter(coupon.getClaimEndTime()))
                || (coupon.getValidTo() != null && at.toLocalDate().isAfter(coupon.getValidTo()))) {
            return ErrorCode.COUPON_ENDED;
        }
        if (coupon.getPerUserLimit() != CouponConstant.UNLIMITED && count >= coupon.getPerUserLimit()) {
            return ErrorCode.COUPON_LIMIT_REACHED;
        }
        if (coupon.getTotalCount() != CouponConstant.UNLIMITED
                && batchIssued >= coupon.getTotalCount() - coupon.getIssuedCount()) {
            return ErrorCode.COUPON_SOLD_OUT;
        }
        return null;
    }

    /**
     * 固定券沿用模板日期，相对有效期从预占当天起算，含首尾两天。
     *
     * @param coupon 当前优惠券模板
     * @param message 首次受理的领取消息
     * @param claimNo 该用户在模板下的领取序号
     * @return 待批量插入的用户券
     */
    private static UserCoupon createInstance(Coupon coupon, CouponClaimMessage message, int claimNo) {
        UserCoupon instance = new UserCoupon();
        instance.setId(IdWorker.getId());
        instance.setCouponId(coupon.getId());
        instance.setUserId(message.getUserId());
        instance.setClaimId(message.getClaimId());
        instance.setClaimNo(claimNo);
        instance.setClaimedAt(message.getClaimedAt());
        if (CouponValidType.FIXED.name().equals(coupon.getValidType())) {
            instance.setValidFrom(coupon.getValidFrom());
            instance.setValidTo(coupon.getValidTo());
        } else {
            LocalDate start = message.getClaimedAt().toLocalDate();
            instance.setValidFrom(start);
            instance.setValidTo(start.plusDays(coupon.getValidDays() - 1L));
        }
        return instance;
    }

    /**
     * 将数据库终态同步到缓存，确定失败时一次性归还预占。
     *
     * @param couponId 目标模板 ID
     * @param claims 已提交的领取结果
     */
    @Override
    public void finishClaims(Long couponId, List<CouponClaim> claims) {
        if (claims.isEmpty()) {
            return;
        }
        Object[] values = claims.stream().map(this::encode).toArray();
        Long settled = redis.execute(FINISH, keys(couponId), values);
        long failures = claims.stream().filter(c -> c.getStatus() == CouponClaim.Status.FAILED).count();
        log.info("Coupon batch committed, couponId={}, results={}, settled={}, failed={}",
                couponId, claims.size(), settled, failures);
    }

    /**
     * 模板修改前暂停预占；仍有在途请求时保持原缓存，避免重建时重复发放。
     *
     * @param coupon 待编辑的优惠券模板
     * @return 持有的缓存切换令牌，未发布的草稿为空
     */
    private String pauseActivity(Coupon coupon) {
        if (CouponStatus.DRAFT.name().equals(coupon.getStatus())) {
            return null;
        }
        String token = UUID.randomUUID().toString();
        String state = run(keys(coupon.getId()), "pause", token);
        ThrowUtils.throwIf(!"LOAD".equals(state), ErrorCode.CONFLICT, "活动正在发券或预热，请稍后重试");
        return token;
    }

    /**
     * 预热已发布模板，只有详情过期时单独补齐配置，不覆盖已有预占和库存。
     *
     * @param couponId 模板 ID
     * @param token 编辑时获取的暂停令牌，首次预热时为空
     */
    private void refreshActivity(Long couponId, String token) {
        try {
            if (token == null) {
                token = UUID.randomUUID().toString();
                String state = run(keys(couponId), "warm", token, configTtl());
                if ("CONFIG".equals(state)) {
                    reloadConfig(couponId, token);
                    return;
                }
                if (!"LOAD".equals(state)) {
                    return;
                }
            }
            Coupon coupon = couponMapper.selectById(couponId);
            if (coupon == null || CouponStatus.DRAFT.name().equals(coupon.getStatus())) {
                run(keys(couponId), "remove", token);
                return;
            }
            int stock = coupon.getTotalCount() == CouponConstant.UNLIMITED ? CouponConstant.UNLIMITED
                    : coupon.getTotalCount() - coupon.getIssuedCount();
            List<String> keys = keys(couponId, "users:" + token, "requests:" + token);
            // 从同一份领取结果同时恢复幂等记录和个人数量。空活动保留占位以识别缓存丢失。
            Map<String, Integer> counts = new HashMap<>();
            Map<String, String> records = new HashMap<>();
            for (CouponClaim claim : couponMapper.selectClaims(couponId, null)) {
                records.put(claim.getUserId() + ":" + claim.getRequestId(), encode(claim));
                if (claim.getStatus() == CouponClaim.Status.SUCCESS) {
                    counts.merge(claim.getUserId().toString(), 1, Integer::sum);
                }
            }
            Map<String, String> users = new HashMap<>();
            counts.forEach((user, count) -> users.put(user, count.toString()));
            stageHash(keys.get(5), users);
            stageHash(keys.get(6), records);
            String result = run(keys, "install", token, encodeDetail(coupon), configTtl(), Integer.toString(stock));
            if (!"OK".equals(result)) {
                log.warn("Coupon cache install deferred, couponId={}", couponId);
            }
        } catch (RuntimeException ex) {
            // 管理端写入已提交，不因预热失败诱导重复创建；令牌超时后会重新加载。
            log.error("Coupon cache refresh failed, couponId={}", couponId, ex);
        }
    }

    /**
     * 给每次写入的详情增加随机过期偏移，避免批量发布的活动同时回源。
     *
     * @return 传给 Redis 的过期秒数，范围为 600 至 660 秒
     */
    private static String configTtl() {
        return Integer.toString(ThreadLocalRandom.current().nextInt(600, 661));
    }

    /**
     * 预热、管理端刷新和过期重建使用相同的活动展示规则。
     *
     * @param coupon 数据库中的优惠券模板
     * @return 不含实时库存和个人计数的详情 JSON
     */
    private String encodeDetail(Coupon coupon) {
        CouponClaimVo detail = new CouponClaimVo();
        BeanUtil.copyProperties(coupon, detail);
        if (detail.getClaimEndTime() == null && coupon.getValidTo() != null) {
            detail.setClaimEndTime(coupon.getValidTo().atTime(23, 59, 59));
        }
        return encode(detail);
    }

    /**
     * 仅持锁实例查询模板。成功写入时由脚本原子释放锁，异常时按令牌解锁。
     *
     * @param couponId 优惠券模板 ID
     * @param token 当前实例持有的详情重建令牌
     */
    private void reloadConfig(Long couponId, String token) {
        List<String> keys = keys(couponId);
        try {
            Coupon coupon = requireCoupon(couponId);
            ThrowUtils.throwIf(CouponStatus.DRAFT.name().equals(coupon.getStatus()), ErrorCode.RESOURCE_NOT_FOUND);
            String state = run(keys, "saveDetail", token, encodeDetail(coupon), configTtl());
            ThrowUtils.throwIf(!"OK".equals(state), ErrorCode.SERVICE_UNAVAILABLE);
        } catch (RuntimeException ex) {
            run(keys, "unlock", token);
            throw ex;
        }
    }

    /**
     * 详情和抢券共用缓存未命中处理。命中时仅执行原脚本，竞争锁失败时短暂退避后再读。
     *
     * @param couponId 优惠券模板 ID
     * @param keys 原请求使用的 Redis 键
     * @param args 原操作及参数，重试沿用原始领取标识和时间
     * @return 详情、预占标识或幂等结果
     */
    private String executeActivity(Long couponId, List<String> keys, String... args) {
        String result = execute(keys, args);
        for (int attempt = 0; attempt < 4 && ("EXPIRED".equals(result) || "WAIT".equals(result)); attempt++) {
            boolean wait = "WAIT".equals(result);
            if (!wait) {
                String token = UUID.randomUUID().toString();
                String state = run(keys, "reload", token, configTtl());
                if ("CONFIG".equals(state)) {
                    reloadConfig(couponId, token);
                }
                wait = "BUSY".equals(state);
            }
            if (wait) {
                try {
                    TimeUnit.MILLISECONDS.sleep((10L << attempt) + ThreadLocalRandom.current().nextInt(5));
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    ThrowUtils.throwException(ErrorCode.SERVICE_UNAVAILABLE, null);
                }
            }
            result = execute(keys, args);
        }
        ThrowUtils.throwIf("EXPIRED".equals(result) || "WAIT".equals(result), ErrorCode.SERVICE_UNAVAILABLE);
        return result;
    }

    /**
     * 以短期临时键分批预写数据，完成后由脚本一次切换到正式键。
     *
     * @param key 持有当前令牌的临时键
     * @param values 预热的领取记录或用户计数
     */
    private void stageHash(String key, Map<String, String> values) {
        redis.opsForHash().put(key, "_ready", "1");
        redis.expire(key, Duration.ofMinutes(2));
        Map<String, String> batch = new HashMap<>();
        for (var item : values.entrySet()) {
            batch.put(item.getKey(), item.getValue());
            if (batch.size() == 500) {
                redis.opsForHash().putAll(key, batch);
                batch.clear();
            }
        }
        if (!batch.isEmpty()) {
            redis.opsForHash().putAll(key, batch);
        }
    }

    /**
     * 预热活动并检查超时预占，补投消息或回写已落库的结果。
     */
    @Override
    public void compensateClaims() {
        List<Coupon> activities = couponMapper.selectList(Wrappers.<Coupon>lambdaQuery().select(Coupon::getId)
                .in(Coupon::getStatus, CouponStatus.ACTIVE.name(), CouponStatus.DISABLED.name()));
        for (Coupon activity : activities) {
            Long couponId = activity.getId();
            try {
                String due = run(keys(couponId), "due", couponId.toString());
                if (!"[]".equals(due)) {
                    reconcile(couponId, Arrays.asList(decode(due, CouponClaim[].class)));
                }
                refreshActivity(couponId, null);
            } catch (RuntimeException ex) {
                log.error("Coupon reconciliation failed, couponId={}", couponId, ex);
            }
        }
    }

    /**
     * 先核对数据库终态，已提交的只回写缓存，其余按原 ID 补发到延迟队列。
     *
     * @param couponId 当前模板 ID
     * @param pending 本次领取的超时预占
     */
    private void reconcile(Long couponId, List<CouponClaim> pending) {
        List<CouponClaimMessage> messages = pending.stream().map(CouponServiceImpl::toMessage).toList();
        List<CouponClaim> completed = couponMapper.selectClaims(couponId, messages);
        finishClaims(couponId, completed);
        for (CouponClaim item : pending) {
            boolean done = completed.stream().anyMatch(c -> c.getUserId().equals(item.getUserId())
                    && c.getRequestId().equals(item.getRequestId()));
            if (!done) {
                publish(item, CouponQueueConfig.RETRY);
            }
        }
    }

    /**
     * 生成统一哈希标签和脚本约定的键顺序，额外键仅在对应操作使用。
     *
     * @param couponId 优惠券模板 ID
     * @param extra 可选的限流键或预热临时键后缀
     * @return 同槽的 Redis 键集合
     */
    private static List<String> keys(Long couponId, String... extra) {
        String prefix = "imagecloud:coupon:{" + couponId + "}:";
        List<String> keys = new ArrayList<>(List.of(prefix + "config", prefix + "stock", prefix + "users",
                prefix + "requests", prefix + "pending"));
        for (String suffix : extra) {
            keys.add(prefix + suffix);
        }
        return keys;
    }

    /**
     * 复用脚本实例和摘要，避免每次抢券重新加载脚本。
     *
     * @param name 脚本文件名
     * @param type 返回值类型
     * @param <T> 脚本返回类型
     * @return Redis 可执行脚本
     */
    private static <T> DefaultRedisScript<T> script(String name, Class<T> type) {
        DefaultRedisScript<T> script = new DefaultRedisScript<>();
        script.setScriptSource(new ResourceScriptSource(new ClassPathResource("scripts/" + name)));
        script.setResultType(type);
        return script;
    }

    /**
     * 统一处理 Redis 不可用，库存未知时禁止回退到数据库直接领取。
     *
     * @param keys 脚本所需的缓存键
     * @param args 操作名及操作参数
     * @return 脚本原始结果
     */
    private String run(List<String> keys, String... args) {
        try {
            String value = redis.execute(CLAIM, keys, (Object[]) args);
            ThrowUtils.throwIf(value == null, ErrorCode.SERVICE_UNAVAILABLE);
            return value;
        } catch (DataAccessException ex) {
            log.warn("Coupon Redis unavailable, operation={}, reason={}", args[0], ex.getClass().getSimpleName());
            ThrowUtils.throwException(ErrorCode.SERVICE_UNAVAILABLE, null);
            return null;
        }
    }

    /**
     * 将抢券脚本返回的拒绝原因映射为统一业务错误码。
     *
     * @param keys 活动缓存键
     * @param args 操作及参数
     * @return 受理标识或请求的 JSON 数据
     */
    private String execute(List<String> keys, String... args) {
        String result = run(keys, args);
        ErrorCode error = switch (result) {
            case "RATE" -> ErrorCode.COUPON_RATE_LIMITED;
            case "EMPTY" -> ErrorCode.COUPON_SOLD_OUT;
            case "LIMIT" -> ErrorCode.COUPON_LIMIT_REACHED;
            case "EARLY" -> ErrorCode.COUPON_NOT_STARTED;
            case "ENDED" -> ErrorCode.COUPON_ENDED;
            case "MISSING" -> ErrorCode.RESOURCE_NOT_FOUND;
            case "BUSY" -> ErrorCode.SERVICE_UNAVAILABLE;
            default -> null;
        };
        ThrowUtils.throwIf(error != null, error);
        return result;
    }

    /**
     * 沿用项目 JSON 序列化配置，保留雪花 ID 的字符串精度和本地时间。
     *
     * @param value 领取消息或缓存对象
     * @return JSON 内容
     */
    private String encode(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot serialize coupon data", ex);
        }
    }

    /**
     * 读取抢券脚本返回的活动信息或领取结果。
     *
     * @param json 缓存中的 JSON 内容
     * @param type 目标类型
     * @param <T> 目标对象类型
     * @return 还原的对象
     */
    private <T> T decode(String json, Class<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot deserialize coupon data", ex);
        }
    }

    /**
     * 尝试核销一张券，条件更新失败说明模板不可用或没有待核销的券。
     *
     * @param couponId 目标模板 ID
     * @return true 表示核销成功
     */
    @Override
    public boolean tryConsume(Long couponId) {
        ThrowUtils.throwIf(couponId == null, ErrorCode.INVALID_REQUEST);
        boolean consumed = couponMapper.tryConsume(couponId) > 0;
        if (consumed) {
            log.info("优惠券核销计数累加成功，couponId={}", couponId);
        } else {
            log.warn("优惠券核销失败，模板不可用或没有待核销的券，couponId={}", couponId);
        }
        return consumed;
    }

    /**
     * 读取未逻辑删除的模板，不存在时抛出资源不存在错误。
     *
     * @param couponId 目标模板 ID
     * @return 数据库中的模板实体
     */
    private Coupon requireCoupon(Long couponId) {
        ThrowUtils.throwIf(couponId == null, ErrorCode.INVALID_REQUEST);
        Coupon coupon = couponMapper.selectById(couponId);
        ThrowUtils.throwIf(coupon == null, ErrorCode.RESOURCE_NOT_FOUND, "优惠券不存在");
        return coupon;
    }

    /**
     * 将模板实体转换为接口返回的详情对象。
     *
     * @param coupon 数据库模板实体
     * @return 优惠券模板详情
     */
    private CouponVo toVo(Coupon coupon) {
        CouponVo vo = new CouponVo();
        BeanUtil.copyProperties(coupon, vo);
        return vo;
    }

    /**
     * 切换优惠形式后清理另一形式的专属字段，保证合并校验看到的是切换后的目标状态。
     * 满减券清空折扣百分比与封顶金额，折扣券清空减免金额。
     *
     * @param coupon 已完成字段合并的模板
     */
    private void clearOtherCouponTypeFields(Coupon coupon) {
        if (CouponType.AMOUNT.name().equals(coupon.getCouponType())) {
            coupon.setDiscountPercent(null);
            coupon.setMaxDiscountCents(null);
        } else if (CouponType.DISCOUNT.name().equals(coupon.getCouponType())) {
            coupon.setDiscountAmountCents(null);
        }
    }

    /**
     * 切换有效期类型后清理另一模式的专属字段。
     * 固定区间券清空领取后有效天数，领取后生效券清空固定起止日期。
     *
     * @param coupon 已完成字段合并的模板
     */
    private void clearOtherValidTypeFields(Coupon coupon) {
        if (CouponValidType.FIXED.name().equals(coupon.getValidType())) {
            coupon.setValidDays(null);
        } else if (CouponValidType.RELATIVE.name().equals(coupon.getValidType())) {
            coupon.setValidFrom(null);
            coupon.setValidTo(null);
        }
    }

    /**
     * 构建只包含本次提交字段的更新条件，供模板更新等场景复用。
     * 非空字段才拼入 SET；一旦提交了优惠形式或有效期类型，就把另一模式的专属字段显式写成 NULL，
     * 因为条件构造器不会自动跳过空值，这一步用于真正清空历史配置。
     *
     * @param coupon 本次提交的模板字段，主键必填，其余字段为空表示不修改
     * @return 带主键条件、编辑时间与可编辑列的更新条件
     */
    private LambdaUpdateWrapper<Coupon> buildEditableUpdateWrapper(Coupon coupon) {
        LambdaUpdateWrapper<Coupon> wrapper = Wrappers.<Coupon>lambdaUpdate()
                .eq(Coupon::getId, coupon.getId())
                .set(coupon.getName() != null, Coupon::getName, coupon.getName())
                .set(coupon.getDescription() != null, Coupon::getDescription, coupon.getDescription())
                .set(coupon.getApplyScope() != null, Coupon::getApplyScope, coupon.getApplyScope())
                .set(coupon.getMinOrderCents() != null, Coupon::getMinOrderCents, coupon.getMinOrderCents())
                .set(coupon.getTotalCount() != null, Coupon::getTotalCount, coupon.getTotalCount())
                .set(coupon.getPerUserLimit() != null, Coupon::getPerUserLimit, coupon.getPerUserLimit())
                .set(coupon.getClaimStartTime() != null, Coupon::getClaimStartTime, coupon.getClaimStartTime())
                .set(coupon.getClaimEndTime() != null, Coupon::getClaimEndTime, coupon.getClaimEndTime())
                .set(coupon.getStatus() != null, Coupon::getStatus, coupon.getStatus());

        if (CouponType.AMOUNT.name().equals(coupon.getCouponType())) {
            wrapper.set(Coupon::getCouponType, coupon.getCouponType())
                    .set(coupon.getDiscountAmountCents() != null,
                            Coupon::getDiscountAmountCents, coupon.getDiscountAmountCents())
                    .set(Coupon::getDiscountPercent, null)
                    .set(Coupon::getMaxDiscountCents, null);
        } else if (CouponType.DISCOUNT.name().equals(coupon.getCouponType())) {
            wrapper.set(Coupon::getCouponType, coupon.getCouponType())
                    .set(coupon.getDiscountPercent() != null,
                            Coupon::getDiscountPercent, coupon.getDiscountPercent())
                    .set(Coupon::getDiscountAmountCents, null)
                    .set(coupon.getMaxDiscountCents() != null,
                            Coupon::getMaxDiscountCents, coupon.getMaxDiscountCents());
        } else {
            wrapper.set(coupon.getCouponType() != null, Coupon::getCouponType, coupon.getCouponType())
                    .set(coupon.getDiscountAmountCents() != null,
                            Coupon::getDiscountAmountCents, coupon.getDiscountAmountCents())
                    .set(coupon.getDiscountPercent() != null,
                            Coupon::getDiscountPercent, coupon.getDiscountPercent())
                    .set(coupon.getMaxDiscountCents() != null,
                            Coupon::getMaxDiscountCents, coupon.getMaxDiscountCents());
        }

        if (CouponValidType.FIXED.name().equals(coupon.getValidType())) {
            wrapper.set(Coupon::getValidType, coupon.getValidType())
                    .set(coupon.getValidFrom() != null, Coupon::getValidFrom, coupon.getValidFrom())
                    .set(coupon.getValidTo() != null, Coupon::getValidTo, coupon.getValidTo())
                    .set(Coupon::getValidDays, null);
        } else if (CouponValidType.RELATIVE.name().equals(coupon.getValidType())) {
            wrapper.set(Coupon::getValidType, coupon.getValidType())
                    .set(coupon.getValidDays() != null, Coupon::getValidDays, coupon.getValidDays())
                    .set(Coupon::getValidFrom, null)
                    .set(Coupon::getValidTo, null);
        } else {
            wrapper.set(coupon.getValidType() != null, Coupon::getValidType, coupon.getValidType())
                    .set(coupon.getValidFrom() != null, Coupon::getValidFrom, coupon.getValidFrom())
                    .set(coupon.getValidTo() != null, Coupon::getValidTo, coupon.getValidTo())
                    .set(coupon.getValidDays() != null, Coupon::getValidDays, coupon.getValidDays());
        }

        return wrapper.setSql("edit_time = CURRENT_TIMESTAMP");
    }

    /**
     * 校验模板字段：枚举闭集、优惠形式与字段互斥、有效期模式与日期组合。
     *
     * @param coupon 待校验的模板
     */
    private void validateCoupon(Coupon coupon) {
        ThrowUtils.throwIf(!StringUtils.hasText(coupon.getCode())
                        || coupon.getCode().length() > CouponConstant.CODE_MAX_LENGTH,
                ErrorCode.VALIDATION_FAILED, "券码不能为空且长度不能超过 32 个字符");
        ThrowUtils.throwIf(!StringUtils.hasText(coupon.getName())
                        || coupon.getName().length() > CouponConstant.NAME_MAX_LENGTH,
                ErrorCode.VALIDATION_FAILED, "优惠券名称不能为空且长度不能超过 32 个字符");
        ThrowUtils.throwIf(coupon.getDescription() != null
                        && coupon.getDescription().length() > CouponConstant.DESCRIPTION_MAX_LENGTH,
                ErrorCode.VALIDATION_FAILED, "使用说明长度不能超过 128 个字符");

        CouponType couponType = parseEnum(CouponType.class, coupon.getCouponType(), "优惠形式");
        parseEnum(CouponScope.class, coupon.getApplyScope(), "适用业务");
        CouponValidType validType = parseEnum(CouponValidType.class, coupon.getValidType(), "有效期类型");
        parseEnum(CouponStatus.class, coupon.getStatus(), "优惠券状态");

        if (couponType == CouponType.AMOUNT) {
            ThrowUtils.throwIf(coupon.getDiscountAmountCents() == null || coupon.getDiscountAmountCents() <= 0,
                    ErrorCode.VALIDATION_FAILED, "满减券必须填写大于 0 的减免金额");
            ThrowUtils.throwIf(coupon.getDiscountPercent() != null,
                    ErrorCode.VALIDATION_FAILED, "满减券不能填写折扣百分比");
            ThrowUtils.throwIf(coupon.getMaxDiscountCents() != null,
                    ErrorCode.VALIDATION_FAILED, "满减券不能填写折扣封顶金额");
        } else {
            ThrowUtils.throwIf(coupon.getDiscountPercent() == null
                            || coupon.getDiscountPercent() < CouponConstant.DISCOUNT_PERCENT_MIN
                            || coupon.getDiscountPercent() > CouponConstant.DISCOUNT_PERCENT_MAX,
                    ErrorCode.VALIDATION_FAILED, "折扣券的折扣百分比必须在 1 到 99 之间");
            ThrowUtils.throwIf(coupon.getDiscountAmountCents() != null,
                    ErrorCode.VALIDATION_FAILED, "折扣券不能填写减免金额");
            ThrowUtils.throwIf(coupon.getMaxDiscountCents() != null && coupon.getMaxDiscountCents() <= 0,
                    ErrorCode.VALIDATION_FAILED, "折扣封顶金额必须大于 0");
        }

        ThrowUtils.throwIf(coupon.getMinOrderCents() == null || coupon.getMinOrderCents() < 0,
                ErrorCode.VALIDATION_FAILED, "使用门槛金额不能小于 0");
        ThrowUtils.throwIf(coupon.getTotalCount() == null || coupon.getTotalCount() < CouponConstant.UNLIMITED,
                ErrorCode.VALIDATION_FAILED, "发行总量必须大于 0，或使用 -1 表示不限量");
        ThrowUtils.throwIf(coupon.getPerUserLimit() == null || coupon.getPerUserLimit() < CouponConstant.UNLIMITED
                        || coupon.getPerUserLimit() == 0,
                ErrorCode.VALIDATION_FAILED, "每人限领数量必须大于 0，或使用 -1 表示不限制");
        LocalDateTime start = coupon.getClaimStartTime();
        LocalDateTime end = coupon.getClaimEndTime();
        ThrowUtils.throwIf((start != null && start.getNano() != 0) || (end != null && end.getNano() != 0),
                ErrorCode.VALIDATION_FAILED, "抢券时间请精确到秒");
        ThrowUtils.throwIf(start != null && end != null && start.isAfter(end),
                ErrorCode.VALIDATION_FAILED, "抢券开始时间不能晚于截止时间");

        if (validType == CouponValidType.FIXED) {
            ThrowUtils.throwIf(coupon.getValidFrom() == null || coupon.getValidTo() == null,
                    ErrorCode.VALIDATION_FAILED, "固定有效期必须填写开始与结束日期");
            ThrowUtils.throwIf(coupon.getValidFrom().isAfter(coupon.getValidTo()),
                    ErrorCode.VALIDATION_FAILED, "有效期开始日期不能晚于结束日期");
            ThrowUtils.throwIf((start != null && start.toLocalDate().isAfter(coupon.getValidTo()))
                            || (end != null && end.toLocalDate().isAfter(coupon.getValidTo())),
                    ErrorCode.VALIDATION_FAILED, "抢券窗口不能超过优惠券失效日期");
            ThrowUtils.throwIf(coupon.getValidDays() != null,
                    ErrorCode.VALIDATION_FAILED, "固定有效期不能填写领取后有效天数");
        } else {
            ThrowUtils.throwIf(coupon.getValidDays() == null || coupon.getValidDays() < 1,
                    ErrorCode.VALIDATION_FAILED, "领取后有效天数必须大于等于 1");
            ThrowUtils.throwIf(coupon.getValidFrom() != null || coupon.getValidTo() != null,
                    ErrorCode.VALIDATION_FAILED, "领取后生效的券不能填写固定有效期日期");
        }
    }

    /**
     * 按枚举名解析取值，取值不在闭集内时抛出校验失败。
     *
     * @param enumType 目标枚举类型
     * @param value 待解析的枚举名
     * @param fieldLabel 字段中文名，用于错误提示
     * @param <E> 枚举类型
     * @return 解析成功的枚举值
     */
    private <E extends Enum<E>> E parseEnum(Class<E> enumType, String value, String fieldLabel) {
        boolean matched = StringUtils.hasText(value)
                && java.util.Arrays.stream(enumType.getEnumConstants()).anyMatch(item -> item.name().equals(value));
        ThrowUtils.throwIf(!matched, ErrorCode.VALIDATION_FAILED, fieldLabel + "取值不合法");
        return Enum.valueOf(enumType, value);
    }

    /**
     * 把关键词转成字面包含匹配的 LIKE 模式，转义 LIKE 的通配符，避免用户输入被当作通配符。
     *
     * @param value 关键词
     * @return 带首尾百分号的匹配模式
     */
    private static String containsPattern(String value) {
        return value == null ? null : "%" + value.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }
}
