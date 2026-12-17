package com.blank.imagecloud.models.vo.coupon;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;

import java.util.List;

/** 领券中心分页查询的结果。 */
@Value
@Schema(description = "领券中心分页结果")
public class CouponOfferPageVo {

    @Schema(description = "当前页的可领取优惠券，按模板 ID 倒序")
    List<CouponOfferVo> records;

    @Schema(description = "符合条件的优惠券模板总数", example = "12")
    long total;

    @Schema(description = "当前页码，从 1 开始", example = "1")
    int page;

    @Schema(description = "每页条数", example = "20")
    int pageSize;
}
