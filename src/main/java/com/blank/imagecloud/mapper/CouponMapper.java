package com.blank.imagecloud.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.blank.imagecloud.models.dto.other.CouponClaimMessage;
import com.blank.imagecloud.models.dto.other.UserCouponCountRow;
import com.blank.imagecloud.models.entity.Coupon;
import com.blank.imagecloud.models.entity.CouponClaim;
import com.blank.imagecloud.models.entity.UserCoupon;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.List;

/**
 * 优惠券模板数据访问接口。
 * 领取与核销使用带条件的单条 UPDATE 原子累加计数，由数据库层拦截超发。
 */
@Mapper
public interface CouponMapper extends BaseMapper<Coupon> {

    /**
     * 模板已锁定且领取时间已复核，按实际新增券数原子累加。
     *
     * @param couponId 模板 ID
     * @param count 本次新增的用户券数量
     * @return 影响行数，0 表示模板不可用或库存不足
     */
    int tryClaim(@Param("couponId") Long couponId, @Param("count") int count);

    /**
     * 按用户和请求标识读取已提交的终态，预热时读取该模板的历史记录。
     *
     * @param couponId 模板 ID
     * @param requests 待查询请求，只有预热时传 null
     * @return 已落库的领取结果
     */
    List<CouponClaim> selectClaims(@Param("couponId") Long couponId, @Param("requests") List<CouponClaimMessage> requests);

    /**
     * 读取指定用户已领到的最大序号，核销和过期不返还领取名额。
     *
     * @param couponId 模板 ID
     * @param userIds 本批去重后的用户 ID
     * @return 每位已领取用户的 ID 和最大领取序号
     */
    List<UserCoupon> selectClaimNumbers(@Param("couponId") Long couponId, @Param("userIds") List<Long> userIds);

    /**
     * 批量写入本次成功发放的用户券。
     *
     * @param coupons 新增用户券
     * @return 插入行数
     */
    int insertUserCoupons(@Param("coupons") List<UserCoupon> coupons);

    /**
     * 批量保存本次首次处理的请求终态。
     *
     * @param claims 新增的成功和失败领取结果
     * @return 插入行数
     */
    int insertClaims(@Param("claims") List<CouponClaim> claims);

    /**
     * 尝试核销一张券：仅在已领取数量大于已核销数量时累加已核销数量。
     *
     * @param couponId 优惠券模板 ID
     * @return 影响行数，0 表示模板不可用或没有待核销的券
     */
    int tryConsume(@Param("couponId") Long couponId);

    /**
     * 按模板分组统计指定用户已发放的券数，一次查询覆盖整页模板。
     *
     * @param userId 登录用户 ID，禁止取客户端入参
     * @param couponIds 本页的优惠券模板 ID，调用方保证非空
     * @return 每个模板对应的已发放券数
     */
    List<UserCouponCountRow> selectUserCouponCounts(@Param("userId") Long userId,
                                                    @Param("couponIds") List<Long> couponIds);

    /**
     * 分页查询本人优惠券，状态语义在 SQL 内合成过期条件。
     *
     * @param page MyBatis-Plus 分页参数，插件自动生成 count 与 LIMIT
     * @param userId 登录用户 ID，禁止取客户端入参
     * @param status 券状态筛选，空表示不按状态过滤
     * @param today 当前日期，用于把未使用但已过期的券归入 EXPIRED
     * @return 按用户券 ID 倒序的分页结果
     */
    Page<UserCoupon> selectMyCoupons(Page<UserCoupon> page, @Param("userId") Long userId,
                                     @Param("status") String status, @Param("today") LocalDate today);
}
