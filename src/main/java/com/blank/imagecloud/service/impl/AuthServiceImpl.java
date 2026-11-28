package com.blank.imagecloud.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.blank.imagecloud.common.ThrowUtils;
import com.blank.imagecloud.config.properties.JwtProperties;
import com.blank.imagecloud.constant.AuthConstant;
import com.blank.imagecloud.constant.UserConstant;
import com.blank.imagecloud.exception.ErrorCode;
import com.blank.imagecloud.mapper.UserAccountMapper;
import com.blank.imagecloud.models.dto.auth.LoginRequest;
import com.blank.imagecloud.models.dto.auth.RegisterRequest;
import com.blank.imagecloud.models.event.AccessTokenRevokedEvent;
import com.blank.imagecloud.models.entity.UserAccount;
import com.blank.imagecloud.models.vo.auth.LoginVo;
import com.blank.imagecloud.models.vo.auth.RefreshVo;
import com.blank.imagecloud.models.vo.auth.RegisterVo;
import com.blank.imagecloud.models.vo.user.LoginUserVo;
import com.blank.imagecloud.models.vo.user.LoginSessionVo;
import com.blank.imagecloud.service.AuthService;
import com.blank.imagecloud.service.UserService;
import com.blank.imagecloud.utils.JwtUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/** 实现账号注册、密码登录和访问令牌会话管理。 */
@Slf4j
@Service
public class AuthServiceImpl implements AuthService {
    private static final String REVOKED_TOKEN_MARKER = "1";
    /** 从资源目录加载刷新会话登记脚本，避免把 Lua 源码内嵌在 Java 类中。 */
    private static final RedisScript<List> REGISTER_SESSION_SCRIPT = loadRegisterSessionScript();

    private final UserAccountMapper userAccountMapper;
    private final UserService userService;
    private final PasswordEncoder passwordEncoder;
    private final JwtEncoder jwtEncoder;
    private final JwtDecoder refreshJwtDecoder;
    private final JwtProperties jwtProperties;
    private final StringRedisTemplate redisTemplate;
    private final ApplicationEventPublisher eventPublisher;
    private final String missingAccountPasswordHash;

    /**
     * 注入认证依赖并生成用于登录失败场景的占位哈希。
     *
     * @param userAccountMapper 用于读写用户账号的 Mapper
     * @param userService 提供账号创建操作的用户服务
     * @param passwordEncoder 注册和登录共用的密码编码器
     * @param jwtEncoder 用于签发访问令牌的编码器
     * @param refreshJwtDecoder 只接受刷新令牌的解码器
     * @param jwtProperties 访问令牌与刷新令牌的签发参数
     * @param redisTemplate 用于读写刷新会话与令牌撤销记录的 Redis 客户端
     * @param eventPublisher 用于通知协作模块的应用事件发布器
     */
    public AuthServiceImpl(UserAccountMapper userAccountMapper, UserService userService, PasswordEncoder passwordEncoder,
                           JwtEncoder jwtEncoder, @Qualifier("refreshJwtDecoder") JwtDecoder refreshJwtDecoder,
                           JwtProperties jwtProperties, StringRedisTemplate redisTemplate,
                           ApplicationEventPublisher eventPublisher) {
        this.userAccountMapper = userAccountMapper;
        this.userService = userService;
        this.passwordEncoder = passwordEncoder;
        this.jwtEncoder = jwtEncoder;
        this.refreshJwtDecoder = refreshJwtDecoder;
        this.jwtProperties = jwtProperties;
        this.redisTemplate = redisTemplate;
        this.eventPublisher = eventPublisher;
        // 缺失账号也执行一次密码校验，减少失败响应耗时差异。
        this.missingAccountPasswordHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    /**
     * 创建正常状态的普通账号，初始权限采用公开注册的默认值。
     *
     * @param request 已校验的注册资料，包含账号、密码和可选昵称
     * @return 新用户 ID 和保留大小写的登录账号
     */
    @Override
    public RegisterVo register(RegisterRequest request) {
        return userService.register(request);
    }

    /**
     * 校验登录凭据和账号状态，签发令牌并返回账号资料。
     *
     * @param request 已校验格式的登录账号和原始密码
     * @return 访问令牌、有效期以及包含账号变更时间的用户资料
     */
    @Override
    public LoginVo login(LoginRequest request) {
        // 账号列区分大小写，MyBatis-Plus 查询自动过滤逻辑删除记录。
        UserAccount account = userAccountMapper.selectOne(Wrappers.<UserAccount>lambdaQuery()
                .eq(UserAccount::getAccount, request.getAccount()));
        String passwordHash = account == null ? missingAccountPasswordHash : account.getPasswordHash();
        boolean passwordMatches = passwordEncoder.matches(request.getPassword(), passwordHash);

        ThrowUtils.throwIf(account == null || !passwordMatches, ErrorCode.INVALID_CREDENTIALS);
        // 凭据正确但账号被停用时单独提示，不签发任何令牌。
        ThrowUtils.throwIf(!UserConstant.STATUS_ACTIVE.equals(account.getStatus()), ErrorCode.ACCOUNT_DISABLED);

        Instant now = Instant.now();
        String refreshTokenId = UUID.randomUUID().toString();
        Jwt refreshToken = JwtUtil.issueRefreshToken(jwtEncoder, jwtProperties, account.getId(), refreshTokenId, now);
        // 先登记刷新会话，超出设备上限时淘汰最早登录的设备。
        registerSession(account.getId(), refreshTokenId, now);
        Jwt token = JwtUtil.issueAccessToken(jwtEncoder, jwtProperties, account.getId(), refreshTokenId, now);
        LoginUserVo user = buildLoginUser(account, LocalDateTime.now());
        // 记录登录结果，凭据和令牌内容不写入日志。
        log.info("User logged in: userId={}, account={}", account.getId(), account.getAccount());
        return new LoginVo(token.getTokenValue(), "Bearer", JwtUtil.expiresInSeconds(token),
                refreshToken.getTokenValue(), JwtUtil.expiresInSeconds(refreshToken), user);
    }

    /**
     * 校验刷新令牌的类型、受众、白名单和账号状态，签发新的访问令牌。
     *
     * @param refreshToken 登录时签发的刷新令牌原文
     * @return 新访问令牌与最新用户资料
     */
    @Override
    public RefreshVo refresh(String refreshToken) {
        Jwt token = decodeRefreshToken(refreshToken);
        Long userId = Long.parseLong(token.getSubject());
        // 白名单只说明该会话仍被允许，时效仍由刷新令牌自身的 exp 控制。
        ThrowUtils.throwIf(!isSessionActive(userId, token.getId()), ErrorCode.INVALID_ACCESS_TOKEN);
        UserAccount account = userService.findAccountForAuthentication(userId);
        ThrowUtils.throwIf(account == null || !UserConstant.STATUS_ACTIVE.equals(account.getStatus()),
                ErrorCode.INVALID_ACCESS_TOKEN);

        Jwt accessToken = JwtUtil.issueAccessToken(jwtEncoder, jwtProperties, userId, token.getId(), Instant.now());
        log.info("Access token refreshed: userId={}", userId);
        return new RefreshVo(accessToken.getTokenValue(), "Bearer", JwtUtil.expiresInSeconds(accessToken),
                buildLoginUser(account, LocalDateTime.now()));
    }

    /**
     * 解码刷新令牌并在格式、签名、受众或声明无效时统一返回无效令牌。
     *
     * @param refreshToken 待校验的刷新令牌原文
     * @return 已通过刷新令牌校验器的 JWT
     */
    private Jwt decodeRefreshToken(String refreshToken) {
        Jwt token = null;
        try {
            token = refreshJwtDecoder.decode(refreshToken);
        } catch (JwtException ignored) {
            // 签名、受众、类型与到期校验失败采用同一业务错误码。
        }
        ThrowUtils.throwIf(token == null, ErrorCode.INVALID_ACCESS_TOKEN);
        return token;
    }

    /**
     * 为会话查询接口读取操作者的最新账号资料并检查账号状态。
     *
     * @param userId 当前请求已验证的操作者 ID
     * @param expiresAt 当前令牌的到期时间
     * @return 最新账号资料和令牌到期时间
     */
    @Override
    public LoginSessionVo getSession(Long userId, Instant expiresAt) {
        UserAccount account = userService.findAccountForAuthentication(userId);
        ThrowUtils.throwIf(account == null || !UserConstant.STATUS_ACTIVE.equals(account.getStatus()),
                ErrorCode.INVALID_ACCESS_TOKEN);
        return new LoginSessionVo(buildLoginUser(account, LocalDateTime.now()), expiresAt);
    }

    /**
     * 原子撤销当前令牌，已撤销时拒绝调用，首次撤销后通知协作模块。
     *
     * @param token 认证拦截器已验签的待撤销令牌
     */
    @Override
    public void logout(Jwt token) {
        Duration remaining = Duration.between(Instant.now(), token.getExpiresAt());

        ThrowUtils.throwIf(remaining.isZero() || remaining.isNegative(), ErrorCode.INVALID_ACCESS_TOKEN);

        // 向上保留到毫秒，保证标记不会先于令牌有效期结束。
        Duration ttl = Duration.ofMillis(remaining.toMillis() + 1);
        boolean revoked = requireRedisResult(() -> redisTemplate.opsForValue()
                .setIfAbsent(AuthConstant.REVOKED_TOKEN_KEY_PREFIX + token.getId(), REVOKED_TOKEN_MARKER, ttl));
        ThrowUtils.throwIf(!revoked, ErrorCode.INVALID_ACCESS_TOKEN);
        // 同步注销本次登录对应的刷新会话，使该会话派生的其他访问令牌立即失效。
        String refreshTokenId = token.getClaimAsString(JwtUtil.PARENT_REFRESH_CLAIM);
        if (StringUtils.hasText(refreshTokenId)) {
            revokeSession(Long.valueOf(token.getSubject()), refreshTokenId);
        }
        log.info("User logged out: userId={}", token.getSubject());
        eventPublisher.publishEvent(new AccessTokenRevokedEvent(token.getId()));
    }

    /**
     * 登记刷新会话并按登录时间淘汰最旧设备，被淘汰的刷新令牌立即写入撤销标记。
     *
     * @param userId 登录用户 ID
     * @param refreshTokenId 本次刷新令牌的 jti
     * @param issuedAt 本次登录时间
     */
    private void registerSession(Long userId, String refreshTokenId, Instant issuedAt) {
        long ttlSeconds = jwtProperties.getRefreshTokenTtl().toSeconds();
        List<?> evicted;
        try {
            evicted = redisTemplate.execute(REGISTER_SESSION_SCRIPT, List.of(sessionKey(userId)),
                    refreshTokenId, Long.toString(issuedAt.toEpochMilli()),
                    Integer.toString(AuthConstant.MAX_REFRESH_SESSIONS), Long.toString(ttlSeconds));
        } catch (DataAccessException exception) {
            log.error("Failed to register refresh session in Redis: userId={}", userId, exception);
            ThrowUtils.throwException(ErrorCode.SERVICE_UNAVAILABLE, "Token session storage is unavailable");
            return;
        }
        ThrowUtils.throwIf(evicted == null, ErrorCode.SERVICE_UNAVAILABLE);
        if (!evicted.isEmpty()) {
            // 被淘汰设备已签发且未过期的访问令牌通过父级标记一并失效。
            revokeMarkers(evicted.stream().map(String::valueOf).toList());
            log.info("Evicted oldest refresh sessions due to device limit: userId={}, count={}",
                    userId, evicted.size());
        }
    }

    /**
     * 查询刷新令牌是否仍在白名单中，Redis 不可用时抛出服务暂不可用。
     *
     * @param userId 用户 ID
     * @param refreshTokenId 刷新令牌 jti
     * @return 在白名单中返回 true
     */
    private boolean isSessionActive(Long userId, String refreshTokenId) {
        try {
            return redisTemplate.opsForZSet().score(sessionKey(userId), refreshTokenId) != null;
        } catch (DataAccessException exception) {
            log.error("Failed to read refresh session from Redis: userId={}", userId, exception);
            ThrowUtils.throwException(ErrorCode.SERVICE_UNAVAILABLE, "Token session storage is unavailable");
            return false;
        }
    }

    /**
     * 移除单个刷新会话并写入撤销标记，使该会话已签发的访问令牌立即失效。
     *
     * @param userId 用户 ID
     * @param refreshTokenId 刷新令牌 jti
     */
    private void revokeSession(Long userId, String refreshTokenId) {
        try {
            redisTemplate.opsForZSet().remove(sessionKey(userId), refreshTokenId);
        } catch (DataAccessException exception) {
            log.error("Failed to remove refresh session from Redis: userId={}", userId, exception);
            ThrowUtils.throwException(ErrorCode.SERVICE_UNAVAILABLE, "Token session storage is unavailable");
            return;
        }
        revokeMarkers(List.of(refreshTokenId));
    }

    /**
     * 清空该用户的会话集合并逐条写入撤销标记，立即让全部设备失效。
     *
     * @param userId 用户 ID
     */
    @Override
    public void revokeAllSessions(Long userId) {
        Set<String> members;
        try {
            members = redisTemplate.opsForZSet().range(sessionKey(userId), 0, -1);
            redisTemplate.delete(sessionKey(userId));
        } catch (DataAccessException exception) {
            log.error("Failed to clear refresh sessions in Redis: userId={}", userId, exception);
            ThrowUtils.throwException(ErrorCode.SERVICE_UNAVAILABLE, "Token session storage is unavailable");
            return;
        }
        if (members != null && !members.isEmpty()) {
            revokeMarkers(List.copyOf(members));
            log.info("Revoked all refresh sessions: userId={}, count={}", userId, members.size());
        }
    }

    /**
     * 为指定刷新令牌写入撤销标记，有效期覆盖刷新令牌的最长寿命。
     *
     * @param refreshTokenIds 需要撤销的刷新令牌 jti
     */
    private void revokeMarkers(List<String> refreshTokenIds) {
        Duration ttl = jwtProperties.getRefreshTokenTtl();
        try {
            for (String refreshTokenId : refreshTokenIds) {
                redisTemplate.opsForValue()
                        .set(AuthConstant.REVOKED_TOKEN_KEY_PREFIX + refreshTokenId, REVOKED_TOKEN_MARKER, ttl);
            }
        } catch (DataAccessException exception) {
            // 撤销标记写入失败时仍保留白名单移除结果，访问令牌最长在有效期内自然过期。
            log.warn("Failed to persist refresh token revocation markers: count={}", refreshTokenIds.size(), exception);
        }
    }

    /**
     * 生成用户刷新会话集合的 Redis 键。
     *
     * @param userId 用户 ID
     * @return 会话有序集合键
     */
    private static String sessionKey(Long userId) {
        return AuthConstant.REFRESH_SESSION_KEY_PREFIX + userId;
    }

    /**
     * 加载资源目录中的刷新会话登记脚本，脚本缺失或无法读取时中止应用初始化。
     *
     * @return 以列表为返回类型的 Redis 脚本
     */
    private static RedisScript<List> loadRegisterSessionScript() {
        DefaultRedisScript<List> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("scripts/register-refresh-session.lua"));
        script.setResultType(List.class);
        script.afterPropertiesSet();
        return script;
    }

    /**
     * 执行撤销记录的 Redis 操作并校验结果可用性。
     *
     * @param operation 返回查询或写入结果的 Redis 操作
     * @return Redis 确认的布尔结果
     */
    private static boolean requireRedisResult(Supplier<Boolean> operation) {
        Boolean result = null;
        try {
            result = operation.get();
        } catch (DataAccessException ignored) {
            // 无法确认 Redis 状态时返回服务暂不可用。
        }
        ThrowUtils.throwIf(result == null, ErrorCode.SERVICE_UNAVAILABLE);
        return Boolean.TRUE.equals(result);
    }

    /**
     * 将用户记录转换为登录和会话接口返回的公开账号资料。
     *
     * @param account 当前有效账号记录
     * @param now 用于判断 VIP 权益是否到期的当前时间
     * @return 账号资料、当前 VIP 状态与数据库时间字段
     */
    private static LoginUserVo buildLoginUser(UserAccount account, LocalDateTime now) {
        LocalDate vipExpiresAt = account.getVipExpiresAt();
        // 到期日期当天仍然有效，次日起视为已过期。
        boolean vipActive = UserConstant.ROLE_VIP.equals(account.getPlatformRole())
                && vipExpiresAt != null && !vipExpiresAt.isBefore(now.toLocalDate());
        return new LoginUserVo(account.getId(), account.getAccount(), account.getDisplayName(),
                account.getPlatformRole(), vipExpiresAt, vipActive,
                account.getEditTime(), account.getUpdateTime(),
                account.getGender(), account.getBio(), account.getEmail(), account.getPhoneNumber(), account.getBirthMonth());
    }

}
