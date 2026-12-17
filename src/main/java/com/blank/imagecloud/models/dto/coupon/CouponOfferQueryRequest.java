package com.blank.imagecloud.models.dto.coupon;

import com.blank.imagecloud.models.dto.PageRequest;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 领券中心列表的查询条件，只暴露分页参数。
 * 可领取范围由服务端固定为生效中、处于领取窗口且未过期的模板，客户端不能改写筛选条件。
 */
@Schema(description = "领券中心分页查询条件")
public class CouponOfferQueryRequest extends PageRequest {
}
