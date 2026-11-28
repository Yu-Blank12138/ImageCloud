package com.blank.imagecloud.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 图片索引同步使用的 RabbitMQ 拓扑。
 *
 * <p>主队列消费失败的消息不会被无限重投，而是进入停放队列，由人工排查或每日全量重建修复。</p>
 */
@Configuration
@ConditionalOnProperty(prefix = "imagecloud.search", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RabbitMqConfig {

    /** 图片索引同步交换机。 */
    public static final String IMAGE_EXCHANGE = "imagecloud.image.exchange";

    /** 图片索引同步主队列。 */
    public static final String IMAGE_SYNC_QUEUE = "imagecloud.image.sync";

    /** 图片索引同步消息的路由键。 */
    public static final String IMAGE_SYNC_ROUTING_KEY = "image.sync";

    /** 消费失败消息的停放队列，避免异常消息阻塞正常消费。 */
    public static final String IMAGE_SYNC_PARKING_QUEUE = "imagecloud.image.sync.parking";

    /** 停放队列的路由键。 */
    public static final String IMAGE_SYNC_PARKING_ROUTING_KEY = "image.sync.parking";

    /**
     * 声明图片索引同步使用的直连交换机。
     *
     * @return 持久化的直连交换机
     */
    @Bean
    public DirectExchange imageIndexExchange() {
        return new DirectExchange(IMAGE_EXCHANGE, true, false);
    }

    /**
     * 声明图片索引同步主队列，并为被拒绝的消息绑定死信路由。
     *
     * @return 持久化主队列
     */
    @Bean
    public Queue imageIndexSyncQueue() {
        return QueueBuilder.durable(IMAGE_SYNC_QUEUE)
                .deadLetterExchange(IMAGE_EXCHANGE)
                .deadLetterRoutingKey(IMAGE_SYNC_PARKING_ROUTING_KEY)
                .build();
    }

    /**
     * 声明消费失败消息的停放队列。
     *
     * @return 持久化停放队列
     */
    @Bean
    public Queue imageIndexParkingQueue() {
        return QueueBuilder.durable(IMAGE_SYNC_PARKING_QUEUE).build();
    }

    /**
     * 绑定主队列到同步路由键。
     *
     * @param imageIndexSyncQueue 主队列
     * @param imageIndexExchange 交换机
     * @return 主队列绑定关系
     */
    @Bean
    public Binding imageIndexSyncBinding(Queue imageIndexSyncQueue, DirectExchange imageIndexExchange) {
        return BindingBuilder.bind(imageIndexSyncQueue).to(imageIndexExchange).with(IMAGE_SYNC_ROUTING_KEY);
    }

    /**
     * 绑定停放队列到停放路由键。
     *
     * @param imageIndexParkingQueue 停放队列
     * @param imageIndexExchange 交换机
     * @return 停放队列绑定关系
     */
    @Bean
    public Binding imageIndexParkingBinding(Queue imageIndexParkingQueue, DirectExchange imageIndexExchange) {
        return BindingBuilder.bind(imageIndexParkingQueue).to(imageIndexExchange).with(IMAGE_SYNC_PARKING_ROUTING_KEY);
    }

    /**
     * 使用 JSON 序列化消息体，消息只携带图片 ID，消费端自行回查数据库。
     *
     * @return JSON 消息转换器
     */
    @Bean
    public MessageConverter imageIndexMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }
}
