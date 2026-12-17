-- 本文件维护各表的最终建表结构，后续结构调整直接修改对应 CREATE TABLE。

CREATE TABLE user_account (
    id BIGINT NOT NULL COMMENT '用户 ID，由应用侧雪花算法生成',
    account VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin
        NOT NULL COMMENT '登录账号，区分大小写',
    password_hash VARCHAR(255) NOT NULL COMMENT '带算法标识的密码哈希',
    display_name VARCHAR(12) DEFAULT NULL COMMENT '展示昵称',
    avatar_url VARCHAR(2048) DEFAULT NULL COMMENT '压缩头像公开固定 URL',
    avatar_original_url VARCHAR(2048) DEFAULT NULL COMMENT '头像原图公开固定 URL',
    gender TINYINT DEFAULT NULL COMMENT '性别，0 未设置，1 男，2 女',
    bio VARCHAR(128) DEFAULT NULL COMMENT '自我介绍',
    email VARCHAR(254) DEFAULT NULL COMMENT '公开联系邮箱',
    phone_number VARCHAR(21) DEFAULT NULL COMMENT '手机号，仅本人和管理员可见',
    birth_month VARCHAR(7) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL COMMENT '出生年月，YYYY-MM',
    platform_role VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin
        NOT NULL DEFAULT 'USER' COMMENT '平台角色',
    status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin
        NOT NULL DEFAULT 'ACTIVE' COMMENT '账号状态',
    vip_expires_at DATE DEFAULT NULL COMMENT 'VIP 到期日期，到期当天仍然有效',
    is_delete TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除，0 未删除，1 已删除',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，由数据库生成，秒精度',
    edit_time DATETIME DEFAULT (created_at) COMMENT '用户最近一次编辑时间，初始为创建时间，本地日期时间，秒精度',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
        ON UPDATE CURRENT_TIMESTAMP COMMENT '最近一次变更时间，由 MySQL 自动维护，本地日期时间，秒精度',

    PRIMARY KEY (id),
    UNIQUE KEY uk_user_account_account (account),
    KEY idx_user_created (is_delete, created_at),
    CONSTRAINT chk_user_account_gender CHECK (gender IN (0, 1, 2)),
    CONSTRAINT chk_user_account_role CHECK (platform_role IN ('USER', 'VIP', 'ADMIN')),
    CONSTRAINT chk_user_account_vip_expiry CHECK (platform_role <> 'VIP' OR vip_expires_at IS NOT NULL),
    CONSTRAINT chk_user_account_status CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT chk_user_account_is_delete CHECK (is_delete IN (0, 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户账号';

-- 图片主表仅保存已提交的图片；创建时间由数据库生成，审核时间由应用写入本地日期时间，更新时间由 MySQL 维护，时间列统一秒精度。
CREATE TABLE image (
    id BIGINT NOT NULL COMMENT '图片 ID，由应用侧雪花算法生成',
    space_id BIGINT DEFAULT NULL COMMENT '所属空间 ID，为空表示不属于任何空间',
    uploader_id BIGINT NOT NULL COMMENT '上传用户 ID',
    name VARCHAR(64) NOT NULL COMMENT '图片展示名称，汉字不超过10个',
    description VARCHAR(256) DEFAULT NULL COMMENT '图片说明',
    categories JSON NOT NULL COMMENT '图片分类数组，元素取自分类闭集，无主题时为 ["其它"]',
    tags JSON NOT NULL COMMENT '标签字符串数组，无标签时由应用写入空数组，每个标签最多 20 个字符',
    original_filename VARCHAR(255) NOT NULL COMMENT '首次上传的原始文件名',
    source_url VARCHAR(512) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '图片来源地址，仅管理员批量导入写入，普通上传为空',
    original_object_key VARCHAR(512) COLLATE utf8mb4_bin NOT NULL COMMENT '原图 COS 对象键，区分大小写',
    thumbnail_object_key VARCHAR(512) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '前端列表展示用压缩图 COS 对象键，区分大小写',
    format VARCHAR(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '原图实际格式，由数据万象识别并统一为小写',
    file_size BIGINT NOT NULL COMMENT '原图大小，单位字节',
    width INT NOT NULL COMMENT '原图宽度，单位像素',
    height INT NOT NULL COMMENT '原图高度，单位像素',
    main_color INT DEFAULT NULL COMMENT '数据万象主色调，0xRRGGBB，为空表示未建立颜色索引',
    vip_only TINYINT NOT NULL DEFAULT 0 COMMENT 'VIP 查看限制，0 无限制，1 仅有效 VIP 可查看，仍需校验空间权限',
    view_count INT NOT NULL DEFAULT 0 COMMENT '图片浏览量，默认 0',
    audit_status TINYINT NOT NULL DEFAULT 0 COMMENT '审核状态，0 未审核，1 通过，2 不通过',
    audit_message VARCHAR(1024) DEFAULT NULL COMMENT '审核信息，未审核时为空',
    auditor_id BIGINT DEFAULT NULL COMMENT '审核人用户 ID，未审核时为空',
    audit_time DATETIME DEFAULT NULL COMMENT '审核时间，本地日期时间，未审核时为空，秒精度',
    is_delete TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除，0 未删除，1 已删除',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，由数据库生成，秒精度',
    edit_time DATETIME DEFAULT (created_at) COMMENT '用户最近一次主动编辑时间，初始为创建时间，本地日期时间，秒精度',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
        ON UPDATE CURRENT_TIMESTAMP COMMENT '最近一次变更时间，由 MySQL 自动维护，本地日期时间，秒精度',

    PRIMARY KEY (id),
    KEY idx_image_space (space_id, is_delete, id),
    KEY idx_image_uploader_created (uploader_id, is_delete, created_at),
    KEY idx_image_created (is_delete, created_at),
    KEY idx_image_gallery_created (space_id, audit_status, is_delete, created_at),
    KEY idx_image_categories (space_id, is_delete, (CAST(categories AS CHAR(16) ARRAY)), id),
    KEY idx_image_hot (space_id, audit_status, is_delete, view_count, id),
    KEY idx_image_original_object (original_object_key),
    KEY idx_image_source_url (source_url),
    CONSTRAINT chk_image_categories CHECK (JSON_TYPE(categories) = 'ARRAY'),
    CONSTRAINT chk_image_tags CHECK (JSON_TYPE(tags) = 'ARRAY'),
    CONSTRAINT chk_image_file_size CHECK (file_size > 0),
    CONSTRAINT chk_image_width CHECK (width > 0),
    CONSTRAINT chk_image_height CHECK (height > 0),
    CONSTRAINT chk_image_vip_only CHECK (vip_only IN (0, 1)),
    CONSTRAINT chk_image_view_count CHECK (view_count >= 0),
    CONSTRAINT chk_image_audit_status CHECK (audit_status IN (0, 1, 2)),
    CONSTRAINT chk_image_is_delete CHECK (is_delete IN (0, 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='图片主表';

-- 记录每个搜索关键词已抓取的候选偏移，用于批量导入按主题续爬。
CREATE TABLE IF NOT EXISTS image_import_cursor (
    query VARCHAR(64) NOT NULL COMMENT '搜索关键词',
    next_offset INT NOT NULL DEFAULT 0 COMMENT '下次抓取时跳过的免费候选数量',
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最近更新时间',
    PRIMARY KEY (query)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='批量导入主题游标';

CREATE TABLE image_favorite (
    id BIGINT NOT NULL COMMENT '收藏记录 ID，雪花算法生成',
    user_id BIGINT NOT NULL COMMENT '收藏用户 ID',
    image_id BIGINT NOT NULL COMMENT '被收藏图片 ID',
    image_name VARCHAR(64) NOT NULL DEFAULT '' COMMENT '收藏时的图片名称快照，图片失效后仍用于列表展示',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '收藏时间，数据库生成，秒精度',
    PRIMARY KEY (id),
    UNIQUE KEY uk_favorite_user_image (user_id, image_id),
    KEY idx_favorite_image (image_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='图片收藏关系';

-- 个人空间与团队空间共用一张表；个人空间通过生成列唯一索引保证一人仅一个。
-- 生效容量上限由生成列实时计算：管理员覆盖优先，其次为角色模板容量与扩展包之和，-1 表示不限。
CREATE TABLE space (
    id BIGINT NOT NULL COMMENT '空间 ID，雪花算法生成',
    name VARCHAR(32) NOT NULL COMMENT '空间名称，个人空间由服务端生成',
    space_type VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin
        NOT NULL COMMENT '空间类型，PERSONAL 个人，TEAM 团队',
    owner_id BIGINT NOT NULL COMMENT '所有者用户 ID',
    base_capacity_bytes BIGINT NOT NULL COMMENT '按所有者身份快照的角色模板容量，-1 表示不限',
    extra_capacity_bytes BIGINT NOT NULL DEFAULT 0 COMMENT '扩展包累加容量',
    capacity_override_bytes BIGINT DEFAULT NULL COMMENT '管理员专属容量覆盖，-1 表示不限，为空表示未覆盖',
    capacity_limit_bytes BIGINT GENERATED ALWAYS AS (
        CASE
            WHEN COALESCE(capacity_override_bytes, base_capacity_bytes) < 0 THEN -1
            ELSE COALESCE(capacity_override_bytes, base_capacity_bytes + extra_capacity_bytes)
        END
    ) STORED COMMENT '生效容量上限，-1 表示不限，由生成列维护',
    used_bytes BIGINT NOT NULL DEFAULT 0 COMMENT '已用容量，未删除图片原图大小之和',
    image_count INT NOT NULL DEFAULT 0 COMMENT '图片张数，仅展示与对账使用，不作为上限',
    is_delete TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除，0 未删除，1 已删除',
    personal_owner_key BIGINT GENERATED ALWAYS AS
        (IF(space_type = 'PERSONAL', owner_id, NULL)) STORED COMMENT '个人空间所有者，用于唯一约束',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，秒精度',
    edit_time DATETIME DEFAULT (created_at) COMMENT '最近一次编辑时间，初始为创建时间，秒精度',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
        ON UPDATE CURRENT_TIMESTAMP COMMENT '最近一次变更时间，由 MySQL 自动维护，秒精度',

    PRIMARY KEY (id),
    UNIQUE KEY uk_space_personal_owner (personal_owner_key),
    KEY idx_space_owner (owner_id, is_delete, space_type),
    CONSTRAINT chk_space_type CHECK (space_type IN ('PERSONAL', 'TEAM')),
    CONSTRAINT chk_space_base_capacity CHECK (base_capacity_bytes >= -1),
    CONSTRAINT chk_space_extra_capacity CHECK (extra_capacity_bytes >= 0),
    CONSTRAINT chk_space_used_bytes CHECK (used_bytes >= 0),
    CONSTRAINT chk_space_image_count CHECK (image_count >= 0),
    CONSTRAINT chk_space_is_delete CHECK (is_delete IN (0, 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='空间';

-- 空间成员关系；个人空间只写入所有者一条，团队空间按角色共同管理。
CREATE TABLE space_member (
    id BIGINT NOT NULL COMMENT '成员记录 ID，雪花算法生成',
    space_id BIGINT NOT NULL COMMENT '空间 ID',
    user_id BIGINT NOT NULL COMMENT '成员用户 ID',
    role VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin
        NOT NULL COMMENT '空间角色，OWNER 所有者，EDITOR 编辑者，VIEWER 查看者',
    joined_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '加入时间，秒精度',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
        ON UPDATE CURRENT_TIMESTAMP COMMENT '最近一次变更时间，由 MySQL 自动维护，秒精度',

    PRIMARY KEY (id),
    UNIQUE KEY uk_space_member (space_id, user_id),
    KEY idx_space_member_user (user_id),
    CONSTRAINT chk_space_member_role CHECK (role IN ('OWNER', 'EDITOR', 'VIEWER'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='空间成员';

-- 容量扩展包购买与发放记录，模拟支付下单即完成并立即累加空间扩容容量。
CREATE TABLE space_capacity_pack (
    id BIGINT NOT NULL COMMENT '记录 ID，雪花算法生成',
    space_id BIGINT NOT NULL COMMENT '空间 ID',
    buyer_id BIGINT NOT NULL COMMENT '购买或发放操作人用户 ID',
    pack_code VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '套餐编码快照',
    capacity_bytes_delta BIGINT NOT NULL COMMENT '本次扩容字节数',
    price_cents INT NOT NULL DEFAULT 0 COMMENT '下单时价格快照，单位分，管理员发放为 0',
    status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin
        NOT NULL DEFAULT 'COMPLETED' COMMENT '状态，PENDING 待支付，COMPLETED 已完成，CANCELLED 已取消',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，秒精度',

    PRIMARY KEY (id),
    KEY idx_capacity_pack_space (space_id, created_at),
    CONSTRAINT chk_capacity_pack_delta CHECK (capacity_bytes_delta > 0),
    CONSTRAINT chk_capacity_pack_price CHECK (price_cents >= 0),
    CONSTRAINT chk_capacity_pack_status CHECK (status IN ('PENDING', 'COMPLETED', 'CANCELLED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='空间容量扩展包记录';

-- 按平台角色维护的空间配额策略，管理员可在线调整；缺少对应行时应用使用代码默认值。
CREATE TABLE space_quota_policy (
    id BIGINT NOT NULL COMMENT '策略 ID，雪花算法生成',
    platform_role VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin
        NOT NULL COMMENT '平台角色，USER/VIP/ADMIN 各一条',
    max_team_spaces INT NOT NULL COMMENT '可创建团队空间数量上限，-1 表示不限',
    personal_capacity_bytes BIGINT NOT NULL COMMENT '个人空间默认容量，-1 表示不限',
    team_capacity_bytes BIGINT NOT NULL COMMENT '团队空间默认容量，-1 表示不限',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，秒精度',
    edit_time DATETIME DEFAULT (created_at) COMMENT '最近一次编辑时间，初始为创建时间，秒精度',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
        ON UPDATE CURRENT_TIMESTAMP COMMENT '最近一次变更时间，由 MySQL 自动维护，秒精度',

    PRIMARY KEY (id),
    UNIQUE KEY uk_space_quota_role (platform_role),
    CONSTRAINT chk_space_quota_role CHECK (platform_role IN ('USER', 'VIP', 'ADMIN')),
    CONSTRAINT chk_space_quota_max_team CHECK (max_team_spaces >= -1),
    CONSTRAINT chk_space_quota_personal CHECK (personal_capacity_bytes >= -1),
    CONSTRAINT chk_space_quota_team CHECK (team_capacity_bytes >= -1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='空间配额策略';

-- AI 改图任务；输入图、涂抹图与结果图仅保存在 ai-tmp 临时前缀，不写入图片主表。
CREATE TABLE ai_edit_task (
    id BIGINT NOT NULL COMMENT '任务 ID，雪花算法生成',
    user_id BIGINT NOT NULL COMMENT '发起用户 ID',
    feature VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin
        NOT NULL COMMENT '功能，EXPAND 扩图，MATTING 抠图，INPAINT 局部消除',
    status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin
        NOT NULL COMMENT '状态，PENDING 排队，RUNNING 处理中，SUCCEEDED 成功，FAILED 失败，CANCELED 已取消',
    provider VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin
        NOT NULL COMMENT '模型厂商，DASHSCOPE 百炼万相，COS_CI 数据万象',
    input_object_key VARCHAR(512) NOT NULL COMMENT '输入图临时对象键',
    mask_object_key VARCHAR(512) DEFAULT NULL COMMENT '涂抹图临时对象键，仅局部消除使用',
    result_object_key VARCHAR(512) DEFAULT NULL COMMENT '结果图临时对象键',
    prompt VARCHAR(800) DEFAULT NULL COMMENT '提示词或参数摘要',
    expand_direction VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin
        DEFAULT NULL COMMENT '扩图方向，ALL、HORIZONTAL 或 VERTICAL，非扩图功能为空',
    expand_scale DOUBLE DEFAULT NULL COMMENT '扩图比例，1.05 到 2.0，非扩图功能为空',
    points_cost INT NOT NULL DEFAULT 0 COMMENT '预扣点数，失败或取消时按该值返还，成功后不再变动',
    provider_task_id VARCHAR(128) DEFAULT NULL COMMENT '厂商异步任务 ID',
    error_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL COMMENT '失败错误码',
    error_message VARCHAR(512) DEFAULT NULL COMMENT '失败原因',
    started_at DATETIME DEFAULT NULL COMMENT '开始处理时间，秒精度',
    finished_at DATETIME DEFAULT NULL COMMENT '结束时间，秒精度',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，秒精度',
    edit_time DATETIME DEFAULT (created_at) COMMENT '最近一次编辑时间，初始为创建时间，秒精度',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
        ON UPDATE CURRENT_TIMESTAMP COMMENT '最近一次变更时间，由 MySQL 自动维护，秒精度',
    -- 进行中任务的用户标识，终态为 NULL，用于唯一索引限制同一用户同时只有一个任务。
    active_user_key BIGINT GENERATED ALWAYS AS (
        CASE WHEN status IN ('PENDING', 'RUNNING') THEN user_id ELSE NULL END
    ) STORED COMMENT '进行中任务的用户标识，仅用于同一用户单任务唯一约束',

    PRIMARY KEY (id),
    KEY idx_ai_edit_task_user (user_id, created_at),
    KEY idx_ai_edit_task_status (status, created_at),
    UNIQUE KEY uk_ai_edit_active_user (active_user_key),
    CONSTRAINT chk_ai_edit_feature CHECK (feature IN ('EXPAND', 'MATTING', 'INPAINT')),
    CONSTRAINT chk_ai_edit_status CHECK (status IN ('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELED')),
    CONSTRAINT chk_ai_edit_points CHECK (points_cost >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='AI 改图任务';

-- 优惠券模板；管理员按批次创建并配置发行量、面额与有效期，用户领取与核销记录另表保存。
-- 有效期支持固定区间与领取后 N 天两种模式，日期精确到天，含首尾当天。
-- 优惠形式、适用范围、状态等枚举闭集与字段互斥规则由后端枚举与请求校验承担，表仅保留数值、日期与计数不变量。
CREATE TABLE coupon (
    id BIGINT NOT NULL COMMENT '优惠券模板 ID，由应用侧雪花算法生成',
    code VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin
        NOT NULL COMMENT '券码或批次编码，管理端展示与检索用，区分大小写',
    name VARCHAR(32) NOT NULL COMMENT '优惠券名称，展示给用户',
    description VARCHAR(128) DEFAULT NULL COMMENT '使用说明',
    coupon_type VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin
        NOT NULL COMMENT '优惠形式，AMOUNT 满减/立减，DISCOUNT 折扣',
    discount_amount_cents INT DEFAULT NULL COMMENT '减免金额，单位分，仅 AMOUNT 使用',
    discount_percent TINYINT DEFAULT NULL COMMENT '折扣百分比，80 表示 8 折，仅 DISCOUNT 使用',
    max_discount_cents INT DEFAULT NULL COMMENT '折扣封顶减免金额，单位分，为空表示不封顶，仅 DISCOUNT 使用',
    min_order_cents INT NOT NULL DEFAULT 0 COMMENT '使用门槛金额，单位分，0 表示无门槛',
    apply_scope VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin
        NOT NULL DEFAULT 'ALL' COMMENT '适用业务，ALL 通用，CAPACITY_PACK 空间扩容，VIP VIP 会员',
    total_count INT NOT NULL COMMENT '发行总量，-1 表示不限量',
    issued_count INT NOT NULL DEFAULT 0 COMMENT '已领取数量，由领取操作原子累加',
    used_count INT NOT NULL DEFAULT 0 COMMENT '已核销数量，由核销操作原子累加',
    per_user_limit INT NOT NULL DEFAULT 1 COMMENT '每人限领数量，-1 表示不限制',
    claim_start_time DATETIME DEFAULT NULL COMMENT '允许领取的起始时间，含该秒，空表示生效后即可领取',
    claim_end_time DATETIME DEFAULT NULL COMMENT '允许领取的截止时间，含该秒，空表示不另设截止时间',
    valid_type VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin
        NOT NULL COMMENT '有效期类型，FIXED 固定区间，RELATIVE 领取后 N 天',
    valid_from DATE DEFAULT NULL COMMENT '有效期开始日期，含当天，仅 FIXED 使用',
    valid_to DATE DEFAULT NULL COMMENT '有效期结束日期，含当天，仅 FIXED 使用',
    valid_days INT DEFAULT NULL COMMENT '领取后有效天数，含领取当天，仅 RELATIVE 使用',
    status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin
        NOT NULL DEFAULT 'DRAFT' COMMENT '状态，DRAFT 草稿，ACTIVE 生效，DISABLED 已停用',
    created_by BIGINT NOT NULL COMMENT '创建管理员用户 ID',
    is_delete TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除，0 未删除，1 已删除',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，由数据库生成，秒精度',
    edit_time DATETIME DEFAULT (created_at) COMMENT '最近一次编辑时间，初始为创建时间，秒精度',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
        ON UPDATE CURRENT_TIMESTAMP COMMENT '最近一次变更时间，由 MySQL 自动维护，秒精度',

    PRIMARY KEY (id),
    UNIQUE KEY uk_coupon_code (code),
    KEY idx_coupon_status (status, is_delete, valid_to, id),
    KEY idx_coupon_created (created_at),
    CONSTRAINT chk_coupon_discount_amount CHECK (discount_amount_cents IS NULL OR discount_amount_cents > 0),
    CONSTRAINT chk_coupon_discount_percent CHECK (discount_percent IS NULL OR discount_percent BETWEEN 1 AND 99),
    CONSTRAINT chk_coupon_max_discount CHECK (max_discount_cents IS NULL OR max_discount_cents > 0),
    CONSTRAINT chk_coupon_min_order CHECK (min_order_cents >= 0),
    CONSTRAINT chk_coupon_total_count CHECK (total_count >= -1),
    CONSTRAINT chk_coupon_issued_count CHECK (issued_count >= 0 AND used_count >= 0),
    CONSTRAINT chk_coupon_total_limit CHECK (total_count < 0 OR issued_count <= total_count),
    CONSTRAINT chk_coupon_used_limit CHECK (used_count <= issued_count),
    CONSTRAINT chk_coupon_per_user CHECK (per_user_limit >= -1),
    CONSTRAINT chk_coupon_claim_window CHECK (claim_start_time IS NULL OR claim_end_time IS NULL OR claim_start_time <= claim_end_time),
    CONSTRAINT chk_coupon_valid_days CHECK (valid_days IS NULL OR valid_days >= 1),
    CONSTRAINT chk_coupon_valid_range CHECK (valid_from IS NULL OR valid_to IS NULL OR valid_from <= valid_to),
    CONSTRAINT chk_coupon_is_delete CHECK (is_delete IN (0, 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='优惠券模板';

-- AI 改图额度余额；按用户与账期记录已用点数，扣减采用原子条件更新，每日对账修复漂移。
CREATE TABLE ai_edit_quota (
    user_id BIGINT NOT NULL COMMENT '用户 ID',
    period CHAR(7) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '账期，格式 yyyy-MM',
    used_points INT NOT NULL DEFAULT 0 COMMENT '本账期已占用点数，失败与取消的任务会返还',
    edit_time DATETIME DEFAULT NULL COMMENT '最近一次编辑时间，由扣减或返还语句显式设置，秒精度',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，秒精度',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
        ON UPDATE CURRENT_TIMESTAMP COMMENT '最近一次变更时间，由 MySQL 自动维护，秒精度',

    PRIMARY KEY (user_id, period),
    KEY idx_ai_edit_quota_period (period),
    CONSTRAINT chk_ai_edit_quota_used CHECK (used_points >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='AI 改图额度余额';

-- 领取请求按模板、登录用户和幂等标识去重。失败终态也保留，避免迟到的消息重复发券。
CREATE TABLE coupon_claim (
    id BIGINT NOT NULL COMMENT '预占时生成的雪花 ID',
    request_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '客户端本次领取的幂等标识',
    coupon_id BIGINT NOT NULL COMMENT '优惠券模板 ID',
    user_id BIGINT NOT NULL COMMENT '领取用户 ID',
    status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '领取结果，SUCCESS 成功，FAILED 失败',
    user_coupon_id BIGINT DEFAULT NULL COMMENT '成功时发放的用户券 ID',
    fail_reason VARCHAR(128) DEFAULT NULL COMMENT '确定失败时的原因',
    requested_at DATETIME NOT NULL COMMENT '服务端预占时间，判断领取窗口和相对有效期的依据',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '数据库写入时间',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '数据库维护的变更时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_claim_request (coupon_id, user_id, request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='优惠券领取结果';

-- 领取序号在同一模板行锁下分配，领取记录和用户券一一对应。
CREATE TABLE user_coupon (
    id BIGINT NOT NULL COMMENT '用户券雪花 ID',
    coupon_id BIGINT NOT NULL COMMENT '优惠券模板 ID',
    user_id BIGINT NOT NULL COMMENT '领取用户 ID',
    claim_id BIGINT NOT NULL COMMENT '领取记录 ID',
    claim_no INT NOT NULL COMMENT '用户在该模板下的领取序号，从 1 开始',
    status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'UNUSED' COMMENT 'UNUSED 未使用，USED 已核销，EXPIRED 已过期',
    valid_from DATE NOT NULL COMMENT '生效日期，含当天',
    valid_to DATE NOT NULL COMMENT '失效日期，含当天',
    claimed_at DATETIME NOT NULL COMMENT '服务端接受领取的时间',
    used_at DATETIME DEFAULT NULL COMMENT '实际核销时间',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '数据库写入时间',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '数据库维护的变更时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_claim_id (claim_id),
    UNIQUE KEY uk_coupon_user_no (coupon_id, user_id, claim_no),
    CONSTRAINT chk_user_coupon_claim_no CHECK (claim_no > 0),
    CONSTRAINT chk_user_coupon_valid_range CHECK (valid_from <= valid_to)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户优惠券实例';
