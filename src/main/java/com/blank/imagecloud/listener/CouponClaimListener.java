package com.blank.imagecloud.listener;

import com.blank.imagecloud.config.CouponQueueConfig;
import com.blank.imagecloud.models.dto.other.CouponClaimMessage;
import com.blank.imagecloud.models.entity.CouponClaim;
import com.blank.imagecloud.service.CouponService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 同批只锁一张模板，跨模板分开提交，部分成功后重投也能按原请求去重。 */
@Component
@RequiredArgsConstructor
public class CouponClaimListener {

    private final CouponService couponService;
    private final ObjectMapper objectMapper;

    /**
     * 按模板聚合，先提交数据库事务，再回写缓存并结束本批消费。
     *
     * @param batch RabbitMQ 汇集的领取消息
     * @throws IOException 消息格式异常时拒绝本批，待核对后补投有效请求
     */
    @RabbitListener(queues = CouponQueueConfig.CLAIM, containerFactory = "couponListenerFactory")
    public void consume(List<Message> batch) throws IOException {
        Map<Long, List<CouponClaimMessage>> groups = new LinkedHashMap<>();
        for (Message item : batch) {
            CouponClaimMessage message = objectMapper.readValue(item.getBody(), CouponClaimMessage.class);
            groups.computeIfAbsent(message.getCouponId(), ignored -> new ArrayList<>()).add(message);
        }
        groups.forEach((couponId, messages) -> {
            List<CouponClaim> claims = couponService.issueClaims(couponId, messages);
            couponService.finishClaims(couponId, claims);
        });
    }
}
