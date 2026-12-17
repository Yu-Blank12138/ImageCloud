package com.blank.imagecloud.models.vo.coupon;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Value;

import java.util.List;

/** 我的优惠券分页查询的结果。 */
@Value
@Schema(description = "我的优惠券分页结果")
public class MyCouponPageVo {

    @Schema(description = "当前页的本人优惠券，按用户券 ID 倒序")
    List<MyCouponVo> records;

    @Schema(description = "符合条件的本人优惠券总数", example = "6")
    long total;

    @Schema(description = "当前页码，从 1 开始", example = "1")
    int page;

    @Schema(description = "每页条数", example = "20")
    int pageSize;
}
