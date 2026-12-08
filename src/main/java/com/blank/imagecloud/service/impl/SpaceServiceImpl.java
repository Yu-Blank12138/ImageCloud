package com.blank.imagecloud.service.impl;

import cn.hutool.core.bean.BeanUtil;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.blank.imagecloud.common.ThrowUtils;
import com.blank.imagecloud.constant.SpaceCapacityPack;
import com.blank.imagecloud.constant.SpaceCapacityPackStatus;
import com.blank.imagecloud.constant.SpaceConstant;
import com.blank.imagecloud.constant.SpaceMemberRole;
import com.blank.imagecloud.constant.SpaceType;
import com.blank.imagecloud.constant.UserConstant;
import com.blank.imagecloud.exception.BusinessException;
import com.blank.imagecloud.exception.ErrorCode;
import com.blank.imagecloud.mapper.SpaceCapacityPackMapper;
import com.blank.imagecloud.mapper.SpaceMapper;
import com.blank.imagecloud.mapper.SpaceMemberMapper;
import com.blank.imagecloud.mapper.SpaceQuotaPolicyMapper;
import com.blank.imagecloud.models.dto.other.space.AdminSpaceRow;
import com.blank.imagecloud.models.dto.other.space.SpaceMemberRow;
import com.blank.imagecloud.models.dto.other.space.SpaceRow;
import com.blank.imagecloud.models.dto.space.AdminSpaceCapacityUpdateRequest;
import com.blank.imagecloud.models.dto.space.AdminSpacePackGrantRequest;
import com.blank.imagecloud.models.dto.space.AdminSpaceQueryRequest;
import com.blank.imagecloud.models.dto.space.AdminSpaceQuotaPolicyUpdateRequest;
import com.blank.imagecloud.models.dto.space.SpaceCreateRequest;
import com.blank.imagecloud.models.dto.space.SpaceMemberAddRequest;
import com.blank.imagecloud.models.dto.space.SpaceMemberUpdateRequest;
import com.blank.imagecloud.models.dto.space.SpacePackPurchaseRequest;
import com.blank.imagecloud.models.dto.space.SpaceUpdateRequest;
import com.blank.imagecloud.models.entity.Space;
import com.blank.imagecloud.models.entity.SpaceCapacityPackRecord;
import com.blank.imagecloud.models.entity.SpaceMember;
import com.blank.imagecloud.models.entity.SpaceQuotaPolicy;
import com.blank.imagecloud.models.entity.UserAccount;
import com.blank.imagecloud.models.vo.space.AdminSpacePageVo;
import com.blank.imagecloud.models.vo.space.AdminSpaceVo;
import com.blank.imagecloud.models.vo.space.SpaceCapacityPackCatalogVo;
import com.blank.imagecloud.models.vo.space.SpaceCapacityPackVo;
import com.blank.imagecloud.models.vo.space.SpaceMemberVo;
import com.blank.imagecloud.models.vo.space.SpaceQuotaPolicyVo;
import com.blank.imagecloud.models.vo.space.SpaceVo;
import com.blank.imagecloud.service.SpaceService;
import com.blank.imagecloud.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** 实现空间、成员、容量配额与扩展包的业务操作。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SpaceServiceImpl implements SpaceService {

    private final SpaceMapper spaceMapper;
    private final SpaceMemberMapper spaceMemberMapper;
    private final SpaceCapacityPackMapper capacityPackMapper;
    private final SpaceQuotaPolicyMapper quotaPolicyMapper;
    private final UserService userService;

    /**
     * 查询当前用户可访问的空间，先确保个人空间存在，再按当前角色同步容量模板。
     *
     * @param userId 当前登录用户 ID
     * @return 个人空间置顶的空间列表
     */
    @Override
    public List<SpaceVo> listAccessibleSpaces(Long userId) {
        ThrowUtils.throwIf(userId == null || userId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ensurePersonalSpace(userId);
        syncOwnedSpaceQuota(userId);
        List<SpaceRow> rows = spaceMapper.selectAccessibleSpaces(userId);
        List<SpaceVo> result = new ArrayList<>(rows.size());
        for (SpaceRow row : rows) {
            result.add(toSpaceVo(row));
        }
        return result;
    }

    /**
     * 读取空间详情，所有者读取前先同步角色模板容量。
     *
     * @param userId 当前登录用户 ID
     * @param spaceId 目标空间 ID
     * @return 空间详情
     */
    @Override
    public SpaceVo getSpace(Long userId, Long spaceId) {
        ThrowUtils.throwIf(userId == null || userId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(spaceId == null || spaceId <= 0, ErrorCode.VALIDATION_FAILED);
        Space space = requireVisibleSpace(userId, spaceId);
        if (Objects.equals(space.getOwnerId(), userId)) {
            syncOwnedSpaceQuota(userId);
            space = spaceMapper.selectById(spaceId);
        }
        List<SpaceRow> rows = spaceMapper.selectAccessibleSpaces(userId);
        for (SpaceRow row : rows) {
            if (Objects.equals(row.getId(), spaceId)) {
                return toSpaceVo(row);
            }
        }
        throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "空间不存在");
    }

    /**
     * 创建团队空间：校验角色可建数量与同名冲突后写入空间与所有者成员记录。
     * 事务用于保证空间与所有者成员同时写入成功。
     *
     * @param userId 当前登录用户 ID
     * @param request 空间名称
     * @return 创建成功的空间详情
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public SpaceVo createTeamSpace(Long userId, SpaceCreateRequest request) {
        ThrowUtils.throwIf(userId == null || userId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(request == null || !StringUtils.hasText(request.getName()), ErrorCode.VALIDATION_FAILED);
        String name = request.getName().strip();
        UserAccount user = requireActiveUser(userId);
        String role = resolveEffectiveRole(user);
        SpaceQuotaPolicy policy = resolveQuotaPolicy(role);
        int maxTeamSpaces = policy.getMaxTeamSpaces();
        if (maxTeamSpaces >= 0) {
            long owned = spaceMapper.selectCount(Wrappers.<Space>lambdaQuery()
                    .eq(Space::getOwnerId, userId)
                    .eq(Space::getSpaceType, SpaceType.TEAM.name()));
            ThrowUtils.throwIf(owned >= maxTeamSpaces, ErrorCode.SPACE_LIMIT_REACHED,
                    "当前身份最多可创建 " + maxTeamSpaces + " 个团队空间");
        }
        long duplicated = spaceMapper.selectCount(Wrappers.<Space>lambdaQuery()
                .eq(Space::getOwnerId, userId)
                .eq(Space::getSpaceType, SpaceType.TEAM.name())
                .eq(Space::getName, name));
        ThrowUtils.throwIf(duplicated > 0, ErrorCode.CONFLICT, "已存在同名团队空间");

        Space space = new Space();
        space.setName(name);
        space.setSpaceType(SpaceType.TEAM.name());
        space.setOwnerId(userId);
        space.setBaseCapacityBytes(policy.getTeamCapacityBytes());
        space.setExtraCapacityBytes(0L);
        space.setUsedBytes(0L);
        space.setImageCount(0);
        ThrowUtils.throwIf(spaceMapper.insert(space) != 1, ErrorCode.INTERNAL_ERROR);
        insertOwnerMember(space.getId(), userId);
        log.info("Team space created: ownerId={}, spaceId={}, name={}", userId, space.getId(), name);
        return getSpace(userId, space.getId());
    }

    /**
     * 修改团队空间名称，个人空间名称由系统生成不允许修改。
     *
     * @param userId 当前登录用户 ID
     * @param request 目标空间 ID 与新名称
     */
    @Override
    public void renameSpace(Long userId, SpaceUpdateRequest request) {
        ThrowUtils.throwIf(userId == null || userId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(request == null || request.getId() == null || request.getId() <= 0,
                ErrorCode.VALIDATION_FAILED);
        ThrowUtils.throwIf(!StringUtils.hasText(request.getName()), ErrorCode.VALIDATION_FAILED);
        Space space = requireOwnedSpace(userId, request.getId());
        ThrowUtils.throwIf(SpaceType.PERSONAL.name().equals(space.getSpaceType()), ErrorCode.ACCESS_DENIED,
                "个人空间名称不可修改");
        String name = request.getName().strip();
        long duplicated = spaceMapper.selectCount(Wrappers.<Space>lambdaQuery()
                .eq(Space::getOwnerId, userId)
                .eq(Space::getSpaceType, SpaceType.TEAM.name())
                .eq(Space::getName, name)
                .ne(Space::getId, space.getId()));
        ThrowUtils.throwIf(duplicated > 0, ErrorCode.CONFLICT, "已存在同名团队空间");
        // 改名同时刷新编辑时间，审计时间统一使用数据库时钟。
        int updated = spaceMapper.update(null, Wrappers.<Space>lambdaUpdate()
                .eq(Space::getId, space.getId())
                .set(Space::getName, name)
                .setSql("edit_time = CURRENT_TIMESTAMP"));
        ThrowUtils.throwIf(updated != 1, ErrorCode.RESOURCE_NOT_FOUND);
        log.info("Space renamed: ownerId={}, spaceId={}, name={}", userId, space.getId(), name);
    }

    /**
     * 删除团队空间，要求空间内已无图片；事务保证成员记录与空间逻辑删除同时完成。
     *
     * @param userId 当前登录用户 ID
     * @param spaceId 目标空间 ID
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteTeamSpace(Long userId, Long spaceId) {
        ThrowUtils.throwIf(userId == null || userId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(spaceId == null || spaceId <= 0, ErrorCode.VALIDATION_FAILED);
        Space space = requireOwnedSpace(userId, spaceId);
        ThrowUtils.throwIf(SpaceType.PERSONAL.name().equals(space.getSpaceType()), ErrorCode.ACCESS_DENIED,
                "个人空间不可删除");
        int imageCount = space.getImageCount() == null ? 0 : space.getImageCount();
        ThrowUtils.throwIf(imageCount > 0, ErrorCode.CONFLICT, "请先清空空间内图片再删除空间");
        spaceMemberMapper.delete(Wrappers.<SpaceMember>lambdaQuery().eq(SpaceMember::getSpaceId, spaceId));
        ThrowUtils.throwIf(spaceMapper.deleteById(spaceId) == 0, ErrorCode.RESOURCE_NOT_FOUND);
        log.info("Team space deleted: ownerId={}, spaceId={}", userId, spaceId);
    }

    /**
     * 查询空间成员列表。
     *
     * @param userId 当前登录用户 ID
     * @param spaceId 目标空间 ID
     * @return 所有者置顶的成员列表
     */
    @Override
    public List<SpaceMemberVo> listMembers(Long userId, Long spaceId) {
        ThrowUtils.throwIf(userId == null || userId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(spaceId == null || spaceId <= 0, ErrorCode.VALIDATION_FAILED);
        requireVisibleSpace(userId, spaceId);
        List<SpaceMemberRow> rows = spaceMemberMapper.selectMemberRows(spaceId);
        List<SpaceMemberVo> result = new ArrayList<>(rows.size());
        for (SpaceMemberRow row : rows) {
            SpaceMemberVo vo = new SpaceMemberVo();
            BeanUtil.copyProperties(row, vo);
            result.add(vo);
        }
        return result;
    }

    /**
     * 向团队空间添加成员，仅所有者可操作，目标账号必须正常且未在空间内。
     *
     * @param operatorId 当前登录用户 ID
     * @param request 目标空间、被添加用户与角色
     */
    @Override
    public void addMember(Long operatorId, SpaceMemberAddRequest request) {
        ThrowUtils.throwIf(operatorId == null || operatorId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(request == null || request.getSpaceId() == null || request.getUserId() == null,
                ErrorCode.VALIDATION_FAILED);
        Space space = requireOwnedSpace(operatorId, request.getSpaceId());
        ThrowUtils.throwIf(SpaceType.PERSONAL.name().equals(space.getSpaceType()), ErrorCode.ACCESS_DENIED,
                "个人空间不支持添加成员");
        ThrowUtils.throwIf(Objects.equals(operatorId, request.getUserId()), ErrorCode.VALIDATION_FAILED,
                "不能重复添加空间所有者");
        String role = normalizeMemberRole(request.getRole());
        UserAccount target = userService.findAccountForAuthentication(request.getUserId());
        ThrowUtils.throwIf(target == null || !UserConstant.STATUS_ACTIVE.equals(target.getStatus()),
                ErrorCode.RESOURCE_NOT_FOUND, "目标用户不存在或不可用");
        long exists = spaceMemberMapper.selectCount(Wrappers.<SpaceMember>lambdaQuery()
                .eq(SpaceMember::getSpaceId, space.getId())
                .eq(SpaceMember::getUserId, request.getUserId()));
        ThrowUtils.throwIf(exists > 0, ErrorCode.CONFLICT, "该用户已是空间成员");
        SpaceMember member = new SpaceMember();
        member.setSpaceId(space.getId());
        member.setUserId(request.getUserId());
        member.setRole(role);
        try {
            spaceMemberMapper.insert(member);
        } catch (DuplicateKeyException e) {
            ThrowUtils.throwIf(true, ErrorCode.CONFLICT, "该用户已是空间成员");
        }
        log.info("Space member added: operatorId={}, spaceId={}, userId={}, role={}",
                operatorId, space.getId(), request.getUserId(), role);
    }

    /**
     * 修改团队空间成员角色，所有者自身角色不可通过该接口变更。
     *
     * @param operatorId 当前登录用户 ID
     * @param request 目标空间、目标成员与新角色
     */
    @Override
    public void updateMemberRole(Long operatorId, SpaceMemberUpdateRequest request) {
        ThrowUtils.throwIf(operatorId == null || operatorId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(request == null || request.getSpaceId() == null || request.getUserId() == null,
                ErrorCode.VALIDATION_FAILED);
        Space space = requireOwnedSpace(operatorId, request.getSpaceId());
        ThrowUtils.throwIf(Objects.equals(space.getOwnerId(), request.getUserId()), ErrorCode.ACCESS_DENIED,
                "不能修改空间所有者的角色");
        String role = normalizeMemberRole(request.getRole());
        SpaceMember member = findMember(space.getId(), request.getUserId());
        ThrowUtils.throwIf(member == null, ErrorCode.RESOURCE_NOT_FOUND, "该用户不是空间成员");
        spaceMemberMapper.update(null, Wrappers.<SpaceMember>lambdaUpdate()
                .eq(SpaceMember::getId, member.getId())
                .set(SpaceMember::getRole, role));
        log.info("Space member role updated: operatorId={}, spaceId={}, userId={}, role={}",
                operatorId, space.getId(), request.getUserId(), role);
    }

    /**
     * 移除团队空间成员，成员上传的图片保留在空间内。
     *
     * @param operatorId 当前登录用户 ID
     * @param spaceId 目标空间 ID
     * @param memberUserId 被移除的成员用户 ID
     */
    @Override
    public void removeMember(Long operatorId, Long spaceId, Long memberUserId) {
        ThrowUtils.throwIf(operatorId == null || operatorId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(spaceId == null || spaceId <= 0 || memberUserId == null || memberUserId <= 0,
                ErrorCode.VALIDATION_FAILED);
        Space space = requireOwnedSpace(operatorId, spaceId);
        ThrowUtils.throwIf(Objects.equals(space.getOwnerId(), memberUserId), ErrorCode.ACCESS_DENIED,
                "不能移除空间所有者");
        int deleted = spaceMemberMapper.delete(Wrappers.<SpaceMember>lambdaQuery()
                .eq(SpaceMember::getSpaceId, spaceId)
                .eq(SpaceMember::getUserId, memberUserId));
        ThrowUtils.throwIf(deleted == 0, ErrorCode.RESOURCE_NOT_FOUND, "该用户不是空间成员");
        log.info("Space member removed: operatorId={}, spaceId={}, userId={}", operatorId, spaceId, memberUserId);
    }

    /**
     * 返回容量扩展包套餐目录。
     *
     * @return 套餐列表
     */
    @Override
    public List<SpaceCapacityPackCatalogVo> listCapacityPackCatalog() {
        List<SpaceCapacityPackCatalogVo> result = new ArrayList<>();
        for (SpaceCapacityPack pack : SpaceCapacityPack.values()) {
            SpaceCapacityPackCatalogVo vo = new SpaceCapacityPackCatalogVo();
            vo.setCode(pack.name());
            vo.setDisplayName(pack.getDisplayName());
            vo.setCapacityBytes(pack.getCapacityBytes());
            vo.setPriceCents(pack.getPriceCents());
            result.add(vo);
        }
        return result;
    }

    /**
     * 模拟支付购买扩展包：写入完成记录并累加空间扩容容量，事务保证两条写入一致。
     *
     * @param userId 当前登录用户 ID
     * @param request 目标空间与套餐编码
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void purchaseCapacityPack(Long userId, SpacePackPurchaseRequest request) {
        ThrowUtils.throwIf(userId == null || userId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(request == null || request.getSpaceId() == null, ErrorCode.VALIDATION_FAILED);
        Space space = requireOwnedSpace(userId, request.getSpaceId());
        ThrowUtils.throwIf(space.getCapacityLimitBytes() != null
                        && space.getCapacityLimitBytes() == SpaceConstant.UNLIMITED_CAPACITY,
                ErrorCode.VALIDATION_FAILED, "当前空间容量不限，无需购买扩容包");
        SpaceCapacityPack pack = SpaceCapacityPack.fromCode(request.getPackCode());
        ThrowUtils.throwIf(pack == null, ErrorCode.VALIDATION_FAILED, "扩容套餐不存在");
        applyPack(space, userId, pack.name(), pack.getCapacityBytes(), pack.getPriceCents());
        log.info("Capacity pack purchased: userId={}, spaceId={}, pack={}, bytes={}",
                userId, space.getId(), pack.name(), pack.getCapacityBytes());
    }

    /**
     * 查询空间扩展包记录，最近记录在前。
     *
     * @param userId 当前登录用户 ID
     * @param spaceId 目标空间 ID
     * @return 扩展包记录
     */
    @Override
    public List<SpaceCapacityPackVo> listCapacityPacks(Long userId, Long spaceId) {
        ThrowUtils.throwIf(userId == null || userId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(spaceId == null || spaceId <= 0, ErrorCode.VALIDATION_FAILED);
        requireVisibleSpace(userId, spaceId);
        List<SpaceCapacityPackRecord> records = capacityPackMapper.selectList(
                Wrappers.<SpaceCapacityPackRecord>lambdaQuery()
                        .eq(SpaceCapacityPackRecord::getSpaceId, spaceId)
                        .orderByDesc(SpaceCapacityPackRecord::getCreatedAt)
                        .orderByDesc(SpaceCapacityPackRecord::getId));
        List<SpaceCapacityPackVo> result = new ArrayList<>(records.size());
        for (SpaceCapacityPackRecord record : records) {
            SpaceCapacityPackVo vo = new SpaceCapacityPackVo();
            BeanUtil.copyProperties(record, vo);
            result.add(vo);
        }
        return result;
    }

    /**
     * 校验空间可见性：所有者或任意成员，否则按空间不存在处理。
     *
     * @param userId 当前登录用户 ID
     * @param spaceId 目标空间 ID
     * @return 空间实体
     */
    @Override
    public Space requireVisibleSpace(Long userId, Long spaceId) {
        Space space = spaceMapper.selectById(spaceId);
        ThrowUtils.throwIf(space == null, ErrorCode.RESOURCE_NOT_FOUND, "空间不存在");
        if (Objects.equals(space.getOwnerId(), userId)) {
            return space;
        }
        ThrowUtils.throwIf(findMember(spaceId, userId) == null, ErrorCode.RESOURCE_NOT_FOUND, "空间不存在");
        return space;
    }

    /**
     * 校验空间写入权限：所有者或编辑者，查看者与外部用户均被拒绝。
     *
     * @param userId 当前登录用户 ID
     * @param spaceId 目标空间 ID
     * @return 空间实体
     */
    @Override
    public Space requireWritableSpace(Long userId, Long spaceId) {
        Space space = spaceMapper.selectById(spaceId);
        ThrowUtils.throwIf(space == null, ErrorCode.RESOURCE_NOT_FOUND, "空间不存在");
        if (Objects.equals(space.getOwnerId(), userId)) {
            return space;
        }
        SpaceMember member = findMember(spaceId, userId);
        ThrowUtils.throwIf(member == null, ErrorCode.RESOURCE_NOT_FOUND, "空间不存在");
        ThrowUtils.throwIf(SpaceMemberRole.VIEWER.name().equals(member.getRole()), ErrorCode.ACCESS_DENIED,
                "当前角色没有空间写入权限");
        return space;
    }

    /**
     * 判断用户是否可写入空间，不抛异常，供详情页权限标记等场景使用。
     *
     * @param userId 当前登录用户 ID
     * @param spaceId 目标空间 ID
     * @return 所有者与编辑者返回 true，其余情况返回 false
     */
    @Override
    public boolean canWriteSpace(Long userId, Long spaceId) {
        Space space = spaceMapper.selectById(spaceId);
        if (space == null) {
            return false;
        }
        if (Objects.equals(space.getOwnerId(), userId)) {
            return true;
        }
        SpaceMember member = findMember(spaceId, userId);
        return member != null && !SpaceMemberRole.VIEWER.name().equals(member.getRole());
    }

    /**
     * 上传前预检：校验写入权限并确认空间仍有可用容量，不实际占用容量。
     *
     * @param userId 当前登录用户 ID
     * @param spaceId 目标空间 ID
     */
    @Override
    public void assertWritableCapacity(Long userId, Long spaceId) {
        Space space = requireWritableSpace(userId, spaceId);
        Long limit = space.getCapacityLimitBytes();
        if (limit != null && limit != SpaceConstant.UNLIMITED_CAPACITY
                && space.getUsedBytes() != null && space.getUsedBytes() >= limit) {
            ThrowUtils.throwException(ErrorCode.SPACE_QUOTA_EXCEEDED, "空间容量已用尽，请清理图片或购买扩容包");
        }
    }

    /**
     * 原子占用空间容量，未命中更新时区分容量不足与空间不存在。
     *
     * @param spaceId 空间 ID
     * @param bytes 本次图片原图字节数
     */
    @Override
    public void consumeCapacity(Long spaceId, long bytes) {
        ThrowUtils.throwIf(spaceId == null || spaceId <= 0, ErrorCode.VALIDATION_FAILED);
        int rows = spaceMapper.tryConsumeCapacity(spaceId, Math.max(bytes, 0));
        if (rows == 1) {
            return;
        }
        Space space = spaceMapper.selectById(spaceId);
        ThrowUtils.throwIf(space == null, ErrorCode.RESOURCE_NOT_FOUND, "空间不存在");
        ThrowUtils.throwException(ErrorCode.SPACE_QUOTA_EXCEEDED, "空间容量已用尽，请清理图片或购买扩容包");
    }

    /**
     * 释放图片占用的空间容量。
     *
     * @param spaceId 空间 ID
     * @param bytes 被删除图片的原图字节数
     */
    @Override
    public void releaseCapacity(Long spaceId, long bytes) {
        if (spaceId == null || spaceId <= 0) {
            return;
        }
        spaceMapper.releaseCapacity(spaceId, Math.max(bytes, 0));
    }

    /**
     * 替换图片后按差额调整空间容量，正向差额超过上限时拒绝。
     *
     * @param spaceId 空间 ID
     * @param oldBytes 替换前字节数
     * @param newBytes 替换后字节数
     */
    @Override
    public void adjustCapacityForReplace(Long spaceId, long oldBytes, long newBytes) {
        if (spaceId == null || spaceId <= 0) {
            return;
        }
        long delta = newBytes - oldBytes;
        if (delta > 0) {
            int rows = spaceMapper.tryExpandUsedBytes(spaceId, delta);
            ThrowUtils.throwIf(rows == 0, ErrorCode.SPACE_QUOTA_EXCEEDED, "替换后的图片超出空间容量上限");
        } else if (delta < 0) {
            spaceMapper.shrinkUsedBytes(spaceId, -delta);
        }
    }

    /**
     * 查询三个平台角色的配额策略，缺失角色返回代码默认值。
     *
     * @return 配额策略列表
     */
    @Override
    public List<SpaceQuotaPolicyVo> listQuotaPolicies() {
        List<SpaceQuotaPolicyVo> result = new ArrayList<>();
        for (String role : List.of(UserConstant.ROLE_USER, UserConstant.ROLE_VIP, UserConstant.ROLE_ADMIN)) {
            SpaceQuotaPolicyVo vo = new SpaceQuotaPolicyVo();
            BeanUtil.copyProperties(resolveQuotaPolicy(role), vo);
            result.add(vo);
        }
        return result;
    }

    /**
     * 更新平台角色的配额策略，记录不存在时创建，存在时刷新编辑时间。
     *
     * @param request 角色与新的配额数值
     */
    @Override
    public void updateQuotaPolicy(AdminSpaceQuotaPolicyUpdateRequest request) {
        ThrowUtils.throwIf(request == null || !StringUtils.hasText(request.getPlatformRole()),
                ErrorCode.VALIDATION_FAILED);
        String role = request.getPlatformRole();
        ThrowUtils.throwIf(!List.of(UserConstant.ROLE_USER, UserConstant.ROLE_VIP, UserConstant.ROLE_ADMIN)
                .contains(role), ErrorCode.VALIDATION_FAILED);
        SpaceQuotaPolicy existing = quotaPolicyMapper.selectOne(Wrappers.<SpaceQuotaPolicy>lambdaQuery()
                .eq(SpaceQuotaPolicy::getPlatformRole, role));
        if (existing == null) {
            SpaceQuotaPolicy policy = new SpaceQuotaPolicy();
            policy.setPlatformRole(role);
            policy.setMaxTeamSpaces(request.getMaxTeamSpaces());
            policy.setPersonalCapacityBytes(request.getPersonalCapacityBytes());
            policy.setTeamCapacityBytes(request.getTeamCapacityBytes());
            quotaPolicyMapper.insert(policy);
        } else {
            quotaPolicyMapper.update(null, Wrappers.<SpaceQuotaPolicy>lambdaUpdate()
                    .eq(SpaceQuotaPolicy::getId, existing.getId())
                    .set(SpaceQuotaPolicy::getMaxTeamSpaces, request.getMaxTeamSpaces())
                    .set(SpaceQuotaPolicy::getPersonalCapacityBytes, request.getPersonalCapacityBytes())
                    .set(SpaceQuotaPolicy::getTeamCapacityBytes, request.getTeamCapacityBytes())
                    .setSql("edit_time = CURRENT_TIMESTAMP"));
        }
        log.info("Space quota policy updated: role={}, maxTeamSpaces={}, personal={}, team={}",
                role, request.getMaxTeamSpaces(), request.getPersonalCapacityBytes(),
                request.getTeamCapacityBytes());
    }

    /**
     * 管理员分页查询空间。
     *
     * @param request 筛选条件与分页参数
     * @return 空间分页结果
     */
    @Override
    public AdminSpacePageVo pageAdminSpaces(AdminSpaceQueryRequest request) {
        ThrowUtils.throwIf(request == null, ErrorCode.VALIDATION_FAILED);
        // 管理类分页统一只支持 10、20、30 三个固定档位。
        ThrowUtils.throwIf(!List.of(10, 20, 30).contains(request.getPageSize()), ErrorCode.VALIDATION_FAILED,
                "每页条数仅支持 10、20、30");
        Page<AdminSpaceRow> page = spaceMapper.selectAdminSpacePage(
                new Page<>(request.getPage(), request.getPageSize()), request);
        List<AdminSpaceVo> records = new ArrayList<>(page.getRecords().size());
        for (AdminSpaceRow row : page.getRecords()) {
            AdminSpaceVo vo = new AdminSpaceVo();
            BeanUtil.copyProperties(row, vo);
            records.add(vo);
        }
        return new AdminSpacePageVo(records, page.getTotal(), request.getPage(), request.getPageSize());
    }

    /**
     * 管理员覆盖单个空间容量上限，空值表示清除覆盖并恢复计算值。
     *
     * @param request 目标空间与覆盖值
     */
    @Override
    public void updateSpaceCapacity(AdminSpaceCapacityUpdateRequest request) {
        ThrowUtils.throwIf(request == null || request.getId() == null || request.getId() <= 0,
                ErrorCode.VALIDATION_FAILED);
        Space space = spaceMapper.selectById(request.getId());
        ThrowUtils.throwIf(space == null, ErrorCode.RESOURCE_NOT_FOUND, "空间不存在");
        Long override = request.getCapacityOverrideBytes();
        ThrowUtils.throwIf(override != null && override < SpaceConstant.UNLIMITED_CAPACITY,
                ErrorCode.VALIDATION_FAILED);
        spaceMapper.update(null, Wrappers.<Space>lambdaUpdate()
                .eq(Space::getId, space.getId())
                .set(Space::getCapacityOverrideBytes, override));
        log.info("Space capacity overridden: spaceId={}, override={}", space.getId(), override);
    }

    /**
     * 管理员手工发放扩容容量，写入记录并累加空间容量。
     *
     * @param operatorId 当前管理员 ID
     * @param request 目标空间与扩容字节数
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void grantCapacity(Long operatorId, AdminSpacePackGrantRequest request) {
        ThrowUtils.throwIf(operatorId == null || operatorId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(request == null || request.getSpaceId() == null
                || request.getCapacityBytesDelta() == null || request.getCapacityBytesDelta() <= 0,
                ErrorCode.VALIDATION_FAILED);
        Space space = spaceMapper.selectById(request.getSpaceId());
        ThrowUtils.throwIf(space == null, ErrorCode.RESOURCE_NOT_FOUND, "空间不存在");
        applyPack(space, operatorId, SpaceConstant.ADMIN_GRANT_PACK_CODE,
                request.getCapacityBytesDelta(), 0);
        log.info("Space capacity granted: operatorId={}, spaceId={}, bytes={}",
                operatorId, space.getId(), request.getCapacityBytesDelta());
    }

    /**
     * 全量重算空间用量，用于每日对账修复漂移。
     */
    @Override
    public void recomputeAllUsage() {
        int rows = spaceMapper.recomputeAllUsage();
        log.info("Space usage recomputed: rows={}", rows);
    }

    /**
     * 写入扩展包记录并累加空间扩容容量，调用方负责事务。
     *
     * @param space 目标空间
     * @param operatorId 购买或发放操作人
     * @param packCode 套餐编码
     * @param capacityBytes 扩容字节数
     * @param priceCents 价格快照
     */
    private void applyPack(Space space, Long operatorId, String packCode, long capacityBytes, int priceCents) {
        SpaceCapacityPackRecord record = new SpaceCapacityPackRecord();
        record.setSpaceId(space.getId());
        record.setBuyerId(operatorId);
        record.setPackCode(packCode);
        record.setCapacityBytesDelta(capacityBytes);
        record.setPriceCents(priceCents);
        record.setStatus(SpaceCapacityPackStatus.COMPLETED.name());
        ThrowUtils.throwIf(capacityPackMapper.insert(record) != 1, ErrorCode.INTERNAL_ERROR);
        int updated = spaceMapper.update(null, Wrappers.<Space>lambdaUpdate()
                .eq(Space::getId, space.getId())
                .setSql("extra_capacity_bytes = extra_capacity_bytes + " + capacityBytes));
        ThrowUtils.throwIf(updated != 1, ErrorCode.RESOURCE_NOT_FOUND, "空间不存在");
    }

    /**
     * 确保当前用户已有个人空间，懒创建并写入所有者成员记录，唯一索引兜底并发创建。
     *
     * @param userId 当前登录用户 ID
     */
    private void ensurePersonalSpace(Long userId) {
        Space existing = spaceMapper.selectOne(Wrappers.<Space>lambdaQuery()
                .eq(Space::getOwnerId, userId)
                .eq(Space::getSpaceType, SpaceType.PERSONAL.name()));
        if (existing != null) {
            return;
        }
        UserAccount user = requireActiveUser(userId);
        String base = StringUtils.hasText(user.getDisplayName()) ? user.getDisplayName() : user.getAccount();
        SpaceQuotaPolicy policy = resolveQuotaPolicy(resolveEffectiveRole(user));
        Space space = new Space();
        space.setName(base + SpaceConstant.PERSONAL_SPACE_NAME_SUFFIX);
        space.setSpaceType(SpaceType.PERSONAL.name());
        space.setOwnerId(userId);
        space.setBaseCapacityBytes(policy.getPersonalCapacityBytes());
        space.setExtraCapacityBytes(0L);
        space.setUsedBytes(0L);
        space.setImageCount(0);
        try {
            spaceMapper.insert(space);
        } catch (DuplicateKeyException e) {
            // 并发请求已创建个人空间，直接复用已有记录。
            log.info("Personal space already created by concurrent request: userId={}", userId);
            return;
        }
        insertOwnerMember(space.getId(), userId);
        log.info("Personal space created: userId={}, spaceId={}", userId, space.getId());
    }

    /**
     * 写入空间所有者成员记录，重复写入按已存在处理。
     *
     * @param spaceId 空间 ID
     * @param ownerId 所有者用户 ID
     */
    private void insertOwnerMember(Long spaceId, Long ownerId) {
        SpaceMember member = new SpaceMember();
        member.setSpaceId(spaceId);
        member.setUserId(ownerId);
        member.setRole(SpaceMemberRole.OWNER.name());
        try {
            spaceMemberMapper.insert(member);
        } catch (DuplicateKeyException e) {
            log.info("Owner member already exists: spaceId={}, ownerId={}", spaceId, ownerId);
        }
    }

    /**
     * 按所有者当前有效角色同步其名下空间的角色模板容量，角色升级或到期后上限随之变化。
     *
     * @param userId 空间所有者用户 ID
     */
    private void syncOwnedSpaceQuota(Long userId) {
        UserAccount user = userService.findAccountForAuthentication(userId);
        if (user == null || !UserConstant.STATUS_ACTIVE.equals(user.getStatus())) {
            return;
        }
        SpaceQuotaPolicy policy = resolveQuotaPolicy(resolveEffectiveRole(user));
        spaceMapper.update(null, Wrappers.<Space>lambdaUpdate()
                .eq(Space::getOwnerId, userId)
                .eq(Space::getSpaceType, SpaceType.PERSONAL.name())
                .ne(Space::getBaseCapacityBytes, policy.getPersonalCapacityBytes())
                .set(Space::getBaseCapacityBytes, policy.getPersonalCapacityBytes()));
        spaceMapper.update(null, Wrappers.<Space>lambdaUpdate()
                .eq(Space::getOwnerId, userId)
                .eq(Space::getSpaceType, SpaceType.TEAM.name())
                .ne(Space::getBaseCapacityBytes, policy.getTeamCapacityBytes())
                .set(Space::getBaseCapacityBytes, policy.getTeamCapacityBytes()));
    }

    /**
     * 读取平台角色的配额策略，缺少记录时回退到代码默认值。
     *
     * @param role 平台角色
     * @return 配额策略
     */
    private SpaceQuotaPolicy resolveQuotaPolicy(String role) {
        SpaceQuotaPolicy policy = quotaPolicyMapper.selectOne(Wrappers.<SpaceQuotaPolicy>lambdaQuery()
                .eq(SpaceQuotaPolicy::getPlatformRole, role));
        return policy != null ? policy : buildDefaultPolicy(role);
    }

    /**
     * 构造平台角色的默认配额策略，不写入数据库。
     *
     * @param role 平台角色
     * @return 默认策略
     */
    private SpaceQuotaPolicy buildDefaultPolicy(String role) {
        SpaceQuotaPolicy policy = new SpaceQuotaPolicy();
        policy.setPlatformRole(role);
        if (UserConstant.ROLE_ADMIN.equals(role)) {
            policy.setMaxTeamSpaces(SpaceConstant.ADMIN_MAX_TEAM_SPACES);
            policy.setPersonalCapacityBytes(SpaceConstant.UNLIMITED_CAPACITY);
            policy.setTeamCapacityBytes(SpaceConstant.UNLIMITED_CAPACITY);
        } else if (UserConstant.ROLE_VIP.equals(role)) {
            policy.setMaxTeamSpaces(SpaceConstant.VIP_MAX_TEAM_SPACES);
            policy.setPersonalCapacityBytes(SpaceConstant.VIP_PERSONAL_CAPACITY);
            policy.setTeamCapacityBytes(SpaceConstant.VIP_TEAM_CAPACITY);
        } else {
            policy.setMaxTeamSpaces(SpaceConstant.USER_MAX_TEAM_SPACES);
            policy.setPersonalCapacityBytes(SpaceConstant.USER_PERSONAL_CAPACITY);
            policy.setTeamCapacityBytes(SpaceConstant.USER_TEAM_CAPACITY);
        }
        return policy;
    }

    /**
     * 计算用户当前有效的平台角色：VIP 到期后按普通用户处理。
     *
     * @param user 用户账号
     * @return 有效角色
     */
    private String resolveEffectiveRole(UserAccount user) {
        if (UserConstant.ROLE_ADMIN.equals(user.getPlatformRole())) {
            return UserConstant.ROLE_ADMIN;
        }
        if (UserConstant.ROLE_VIP.equals(user.getPlatformRole())
                && user.getVipExpiresAt() != null
                && !user.getVipExpiresAt().isBefore(LocalDate.now())) {
            return UserConstant.ROLE_VIP;
        }
        return UserConstant.ROLE_USER;
    }

    /**
     * 读取正常状态用户，不存在或不可用时按登录态无效处理。
     *
     * @param userId 用户 ID
     * @return 用户账号
     */
    private UserAccount requireActiveUser(Long userId) {
        UserAccount user = userService.findAccountForAuthentication(userId);
        ThrowUtils.throwIf(user == null || !UserConstant.STATUS_ACTIVE.equals(user.getStatus()),
                ErrorCode.INVALID_ACCESS_TOKEN);
        return user;
    }

    /**
     * 读取空间成员关系。
     *
     * @param spaceId 空间 ID
     * @param userId 用户 ID
     * @return 成员关系，不存在时返回 null
     */
    private SpaceMember findMember(Long spaceId, Long userId) {
        return spaceMemberMapper.selectOne(Wrappers.<SpaceMember>lambdaQuery()
                .eq(SpaceMember::getSpaceId, spaceId)
                .eq(SpaceMember::getUserId, userId));
    }

    /**
     * 校验当前用户是空间所有者，团队空间管理操作均要求该权限。
     *
     * @param userId 当前登录用户 ID
     * @param spaceId 空间 ID
     * @return 空间实体
     */
    private Space requireOwnedSpace(Long userId, Long spaceId) {
        Space space = spaceMapper.selectById(spaceId);
        ThrowUtils.throwIf(space == null, ErrorCode.RESOURCE_NOT_FOUND, "空间不存在");
        ThrowUtils.throwIf(!Objects.equals(space.getOwnerId(), userId), ErrorCode.ACCESS_DENIED,
                "仅空间所有者可执行该操作");
        return space;
    }

    /**
     * 规整成员角色，仅允许编辑者与查看者。
     *
     * @param role 提交的角色
     * @return 合法角色名
     */
    private String normalizeMemberRole(String role) {
        ThrowUtils.throwIf(role == null
                        || (!SpaceMemberRole.EDITOR.name().equals(role) && !SpaceMemberRole.VIEWER.name().equals(role)),
                ErrorCode.VALIDATION_FAILED, "成员角色只能为 EDITOR 或 VIEWER");
        return role;
    }

    /**
     * 将空间列表行投影为返回对象。
     *
     * @param row 空间列表行
     * @return 空间信息
     */
    private SpaceVo toSpaceVo(SpaceRow row) {
        SpaceVo vo = new SpaceVo();
        BeanUtil.copyProperties(row, vo);
        return vo;
    }
}
