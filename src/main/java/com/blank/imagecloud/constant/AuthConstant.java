package com.blank.imagecloud.constant;

/** 请求认证和注销使用的服务端属性及 Redis 键。 */
public final class AuthConstant {
    /** 通过验签和撤销检查的当前请求令牌。 */
    public static final String CURRENT_TOKEN_ATTRIBUTE = "com.blank.imagecloud.currentToken";
    /** 令牌撤销记录使用此前缀加 JWT 的 jti。 */
    public static final String REVOKED_TOKEN_KEY_PREFIX = "imagecloud:auth:revoked:";
    /** 用户刷新会话集合使用此前缀加用户 ID，成员为 refresh 令牌的 jti 并按登录时间排序。 */
    public static final String REFRESH_SESSION_KEY_PREFIX = "imagecloud:auth:refresh-user:";
    /** 单个用户同时保留的刷新会话上限，超出时淘汰最早登录的设备。 */
    public static final int MAX_REFRESH_SESSIONS = 3;

    /**
     * 防止实例化认证常量类。
     */
    private AuthConstant() {
    }
}
