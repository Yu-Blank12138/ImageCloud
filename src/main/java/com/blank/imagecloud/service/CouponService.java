package com.blank.imagecloud.service;

import com.blank.imagecloud.models.dto.coupon.AdminCouponCreateRequest;
import com.blank.imagecloud.models.dto.coupon.AdminCouponQueryRequest;
import com.blank.imagecloud.models.dto.coupon.AdminCouponUpdateRequest;
import com.blank.imagecloud.models.dto.coupon.CouponOfferQueryRequest;
import com.blank.imagecloud.models.dto.coupon.MyCouponQueryRequest;
import com.blank.imagecloud.models.dto.other.CouponClaimMessage;
import com.blank.imagecloud.models.entity.CouponClaim;
import com.blank.imagecloud.models.vo.coupon.AdminCouponPageVo;
import com.blank.imagecloud.models.vo.coupon.CouponClaimResultVo;
import com.blank.imagecloud.models.vo.coupon.CouponClaimVo;
import com.blank.imagecloud.models.vo.coupon.CouponOfferPageVo;
import com.blank.imagecloud.models.vo.coupon.CouponVo;
import com.blank.imagecloud.models.vo.coupon.MyCouponPageVo;

import java.util.List;

/**
 * 管理优惠券模板、抢券受理、异步发券及领取结果。
 */
public interface CouponService {

    /**
     * 发布优惠券模板，券码重复时返回冲突错误。
     *
     * @param operatorId 创建人管理员用户 ID
     * @param request 券码、名称、优惠规则与有效期
     * @return 创建后的模板详情
     */
    CouponVo createByAdmin(Long operatorId, AdminCouponCreateRequest request);

    /**
     * 修改优惠券模板，只更新非空字段，券码创建后不可修改。
     * 切换优惠形式或有效期类型时，另一模式的专属字段会被自动清空。
     *
     * @param request 目标模板 ID 与需要修改的字段
     */
    void updateByAdmin(AdminCouponUpdateRequest request);

    /**
     * 逻辑删除优惠券模板，已领取的券是否继续可用由券实例决定。
     *
     * @param couponId 目标模板 ID
     */
    void deleteByAdmin(Long couponId);

    /**
     * 按主键查询优惠券模板详情，已删除或不存在时抛出资源不存在错误。
     *
     * @param couponId 目标模板 ID
     * @return 优惠券模板详情
     */
    CouponVo getAdminCoupon(Long couponId);

    /**
     * 按条件分页查询优惠券模板，券码与名称按字面包含匹配。
     *
     * @param request 筛选条件与分页参数
     * @return 按模板 ID 倒序的分页结果
     */
    AdminCouponPageVo pageAdminCoupons(AdminCouponQueryRequest request);

    /**
     * 查询活动信息及本人已占用名额。
     *
     * @param couponId 模板 ID
     * @param userId 登录用户 ID
     * @return 活动详情
     */
    CouponClaimVo getActivity(Long couponId, Long userId);

    /**
     * 分页查询领券中心当前可领取的优惠券模板，附带缓存库存与本人已领取数量。
     *
     * @param userId 登录用户 ID，用于统计本人已领取数量
     * @param request 分页参数
     * @return 按模板 ID 倒序的分页结果
     */
    CouponOfferPageVo pageOffers(Long userId, CouponOfferQueryRequest request);

    /**
     * 分页查询本人已领取的优惠券，优惠规则取自模板，模板删除后使用兜底名称。
     *
     * @param userId 登录用户 ID，禁止取客户端入参
     * @param request 状态筛选与分页参数
     * @return 按用户券 ID 倒序的分页结果
     */
    MyCouponPageVo pageMyCoupons(Long userId, MyCouponQueryRequest request);

    /**
     * 原子预占库存并提交异步发券任务。
     *
     * @param couponId 模板 ID
     * @param userId 登录用户 ID
     * @param requestId 本次领取的幂等标识
     * @return 受理状态或原领取结果
     */
    CouponClaimResultVo claim(Long couponId, Long userId, String requestId);

    /**
     * 查询本人在指定活动下的领取请求。
     *
     * @param couponId 模板 ID
     * @param userId 登录用户 ID
     * @param requestId 本次领取的幂等标识
     * @return 发券进度及结果
     */
    CouponClaimResultVo getClaimResult(Long couponId, Long userId, String requestId);

    /**
     * 按模板分批发券，重复消息复用原结果。
     *
     * @param couponId 当前批次的模板 ID
     * @param messages 同一模板的领取消息
     * @return 数据库已提交的领取终态
     */
    List<CouponClaim> issueClaims(Long couponId, List<CouponClaimMessage> messages);

    /**
     * 将数据库终态同步到缓存，确定失败时一次性归还预占。
     *
     * @param couponId 目标模板 ID
     * @param claims 已提交的领取结果
     */
    void finishClaims(Long couponId, List<CouponClaim> claims);

    /**
     * 预热活动并检查超时预占，补投消息或回写已落库的结果。
     */
    void compensateClaims();

    /**
     * 尝试核销一张券并累加已核销数量，已核销数量不会超过已领取数量。
     *
     * @param couponId 目标模板 ID
     * @return true 表示核销成功，false 表示模板不可用或没有待核销的券
     */
    boolean tryConsume(Long couponId);
}
