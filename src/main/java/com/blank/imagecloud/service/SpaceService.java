package com.blank.imagecloud.service;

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
import com.blank.imagecloud.models.vo.space.AdminSpacePageVo;
import com.blank.imagecloud.models.vo.space.SpaceCapacityPackCatalogVo;
import com.blank.imagecloud.models.vo.space.SpaceCapacityPackVo;
import com.blank.imagecloud.models.vo.space.SpaceMemberVo;
import com.blank.imagecloud.models.vo.space.SpaceQuotaPolicyVo;
import com.blank.imagecloud.models.vo.space.SpaceVo;

import java.util.List;

/**
 * 定义空间、空间成员、容量配额与扩展包的读写操作。
 * 图片模块通过本接口校验空间权限并原子扣减容量。
 */
public interface SpaceService {

    /**
     * 查询当前用户可访问的空间，个人空间不存在时自动创建。
     * 返回前按所有者当前平台角色同步角色模板容量，保证 VIP 开通或到期后上限及时变化。
     *
     * @param userId 当前登录用户 ID
     * @return 个人空间置顶、其余按创建时间倒序的空间列表
     */
    List<SpaceVo> listAccessibleSpaces(Long userId);

    /**
     * 读取单个空间详情，仅所有者与成员可见。
     *
     * @param userId 当前登录用户 ID
     * @param spaceId 目标空间 ID
     * @return 空间详情
     */
    SpaceVo getSpace(Long userId, Long spaceId);

    /**
     * 创建团队空间，数量受所有者平台角色限制，同所有者下名称不可重复。
     *
     * @param userId 当前登录用户 ID，同时作为空间所有者
     * @param request 空间名称
     * @return 创建成功的空间详情
     */
    SpaceVo createTeamSpace(Long userId, SpaceCreateRequest request);

    /**
     * 修改团队空间名称，个人空间名称由系统维护不可修改。
     *
     * @param userId 当前登录用户 ID
     * @param request 目标空间 ID 与新名称
     */
    void renameSpace(Long userId, SpaceUpdateRequest request);

    /**
     * 删除团队空间，要求空间内已无图片。
     *
     * @param userId 当前登录用户 ID
     * @param spaceId 目标空间 ID
     */
    void deleteTeamSpace(Long userId, Long spaceId);

    /**
     * 查询空间成员列表，所有者置顶。
     *
     * @param userId 当前登录用户 ID
     * @param spaceId 目标空间 ID
     * @return 成员列表
     */
    List<SpaceMemberVo> listMembers(Long userId, Long spaceId);

    /**
     * 向团队空间添加成员，仅所有者可操作。
     *
     * @param operatorId 当前登录用户 ID
     * @param request 目标空间、被添加用户与成员角色
     */
    void addMember(Long operatorId, SpaceMemberAddRequest request);

    /**
     * 修改团队空间成员角色，仅所有者可操作且不涉及所有者角色。
     *
     * @param operatorId 当前登录用户 ID
     * @param request 目标空间、目标成员与新角色
     */
    void updateMemberRole(Long operatorId, SpaceMemberUpdateRequest request);

    /**
     * 移除团队空间成员，仅所有者可操作，成员在空间内上传的图片保留。
     *
     * @param operatorId 当前登录用户 ID
     * @param spaceId 目标空间 ID
     * @param memberUserId 被移除的成员用户 ID
     */
    void removeMember(Long operatorId, Long spaceId, Long memberUserId);

    /**
     * 返回可购买的容量扩展包套餐目录。
     *
     * @return 套餐列表
     */
    List<SpaceCapacityPackCatalogVo> listCapacityPackCatalog();

    /**
     * 购买容量扩展包，当前为模拟支付，下单即完成并立即累加空间容量。
     *
     * @param userId 当前登录用户 ID
     * @param request 目标空间与套餐编码
     */
    void purchaseCapacityPack(Long userId, SpacePackPurchaseRequest request);

    /**
     * 查询空间扩展包购买与发放记录，最近记录在前。
     *
     * @param userId 当前登录用户 ID
     * @param spaceId 目标空间 ID
     * @return 扩展包记录列表
     */
    List<SpaceCapacityPackVo> listCapacityPacks(Long userId, Long spaceId);

    /**
     * 校验当前用户可查看空间：所有者或任意成员，否则按空间不存在处理。
     *
     * @param userId 当前登录用户 ID
     * @param spaceId 目标空间 ID
     * @return 校验通过的空间实体
     */
    Space requireVisibleSpace(Long userId, Long spaceId);

    /**
     * 校验当前用户可写入空间：所有者或编辑者，查看者与外部用户均被拒绝。
     *
     * @param userId 当前登录用户 ID
     * @param spaceId 目标空间 ID
     * @return 校验通过的空间实体
     */
    Space requireWritableSpace(Long userId, Long spaceId);

    /**
     * 判断当前用户是否可写入空间，用于详情展示等无法直接抛错的场景。
     *
     * @param userId 当前登录用户 ID
     * @param spaceId 目标空间 ID
     * @return 所有者与编辑者返回 true，查看者、外部用户或空间不存在返回 false
     */
    boolean canWriteSpace(Long userId, Long spaceId);

    /**
     * 校验当前用户可写入空间且空间仍有可用容量，用于上传前的快速失败，不占用容量。
     *
     * @param userId 当前登录用户 ID
     * @param spaceId 目标空间 ID
     */
    void assertWritableCapacity(Long userId, Long spaceId);

    /**
     * 原子占用空间容量，已用容量小于上限时放行，因此最后一张图片允许略微超出上限。
     *
     * @param spaceId 空间 ID
     * @param bytes 本次图片原图字节数
     */
    void consumeCapacity(Long spaceId, long bytes);

    /**
     * 图片删除后释放空间容量与图片张数。
     *
     * @param spaceId 空间 ID
     * @param bytes 被删除图片的原图字节数
     */
    void releaseCapacity(Long spaceId, long bytes);

    /**
     * 替换图片后按原图大小差额调整空间容量，替换后不得超过上限。
     *
     * @param spaceId 空间 ID
     * @param oldBytes 替换前原图字节数
     * @param newBytes 替换后原图字节数
     */
    void adjustCapacityForReplace(Long spaceId, long oldBytes, long newBytes);

    /**
     * 查询三个平台角色的空间配额策略，缺失角色返回代码默认值。
     *
     * @return 配额策略列表
     */
    List<SpaceQuotaPolicyVo> listQuotaPolicies();

    /**
     * 更新指定平台角色的空间配额策略，记录不存在时创建。
     *
     * @param request 角色与新的配额数值
     */
    void updateQuotaPolicy(AdminSpaceQuotaPolicyUpdateRequest request);

    /**
     * 管理员按条件分页查询空间。
     *
     * @param request 所有者、空间类型、名称与分页参数
     * @return 空间分页结果
     */
    AdminSpacePageVo pageAdminSpaces(AdminSpaceQueryRequest request);

    /**
     * 管理员覆盖单个空间的容量上限，覆盖值优先于角色策略与扩展包。
     *
     * @param request 目标空间与覆盖值，空值表示清除覆盖
     */
    void updateSpaceCapacity(AdminSpaceCapacityUpdateRequest request);

    /**
     * 管理员手工为空间发放扩容容量。
     *
     * @param operatorId 当前管理员 ID
     * @param request 目标空间与扩容字节数
     */
    void grantCapacity(Long operatorId, AdminSpacePackGrantRequest request);

    /**
     * 按图片表全量重算各空间已用容量与图片张数，用于每日对账修复漂移。
     */
    void recomputeAllUsage();
}
