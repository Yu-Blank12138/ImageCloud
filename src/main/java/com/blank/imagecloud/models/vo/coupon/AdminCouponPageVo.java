package com.blank.imagecloud.models.vo.coupon;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;

import java.util.List;

/** 管理员优惠券分页查询的结果。 */
@Value
@Schema(description = "管理员优惠券分页结果")
public class AdminCouponPageVo {
    @Schema(description = "当前页的优惠券模板详情，按模板 ID 倒序")
    List<CouponVo> records;

    @Schema(description = "未逻辑删除的优惠券模板总数", example = "42")
    long total;

    @Schema(description = "当前页码，从 1 开始", example = "1")
    int page;

    @Schema(description = "每页条数", example = "20")
    int pageSize;
}
