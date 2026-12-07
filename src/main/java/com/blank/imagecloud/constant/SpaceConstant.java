package com.blank.imagecloud.constant;

/** 空间容量、配额策略与扩展包相关常量。 */
public final class SpaceConstant {

    /** 容量数值使用 -1 表示不限。 */
    public static final long UNLIMITED_CAPACITY = -1L;

    /** 1 GB 的字节数，容量统一按二进制换算。 */
    public static final long GIGABYTE = 1024L * 1024 * 1024;

    /** 空间名称上限，与 space.name 的 VARCHAR(32) 一致。 */
    public static final int NAME_MAX_LENGTH = 32;

    /** 个人空间默认名称后缀，前缀为所有者昵称或账号。 */
    public static final String PERSONAL_SPACE_NAME_SUFFIX = "的空间";

    /** 普通用户个人空间默认容量。 */
    public static final long USER_PERSONAL_CAPACITY = 5 * GIGABYTE;

    /** 普通用户团队空间默认容量。 */
    public static final long USER_TEAM_CAPACITY = 10 * GIGABYTE;

    /** VIP 个人空间默认容量。 */
    public static final long VIP_PERSONAL_CAPACITY = 50 * GIGABYTE;

    /** VIP 团队空间默认容量。 */
    public static final long VIP_TEAM_CAPACITY = 100 * GIGABYTE;

    /** 普通用户可创建的团队空间数量。 */
    public static final int USER_MAX_TEAM_SPACES = 1;

    /** VIP 可创建的团队空间数量。 */
    public static final int VIP_MAX_TEAM_SPACES = 5;

    /** 管理员团队空间数量不限。 */
    public static final int ADMIN_MAX_TEAM_SPACES = -1;

    /** 管理员发放扩展包时写入的套餐编码。 */
    public static final String ADMIN_GRANT_PACK_CODE = "ADMIN_GRANT";

    /** 空间内图片免审核时写入的审核信息。 */
    public static final String AUDIT_MESSAGE_SPACE_AUTO_APPROVED = "空间内图片，免审核";

    private SpaceConstant() {
    }
}
