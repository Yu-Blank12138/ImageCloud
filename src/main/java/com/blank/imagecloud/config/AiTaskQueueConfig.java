package com.blank.imagecloud.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * AI 改图任务分发使用的 RabbitMQ 拓扑。
 *
 * <p>提交任务后只投递任务 ID，消费端抢占任务并提交厂商，实现多实例竞争消费与削峰；
 * 消费失败的消息进入停放队列，由低频扫描兜底重投，避免消息丢失导致任务长期排队。</p>
 */
@Configuration
@ConditionalOnProperty(prefix = "imagecloud.ai", name = "mq-enabled", havingValue = "true", matchIfMissing = true)
public class AiTaskQueueConfig {

    /** AI 改图任务分发交换机。 */
    public static final String AI_TASK_EXCHANGE = "imagecloud.ai.exchange";

    /** AI 改图任务分发主队列。 */
    public static final String AI_TASK_DISPATCH_QUEUE = "imagecloud.ai.dispatch";

    /** AI 改图任务分发路由键。 */
    public static final String AI_TASK_DISPATCH_ROUTING_KEY = "ai.dispatch";

    /** 消费失败消息的停放队列。 */
    public static final String AI_TASK_PARKING_QUEUE = "imagecloud.ai.dispatch.parking";

    /** 停放队列的路由键。 */
    public static final String AI_TASK_PARKING_ROUTING_KEY = "ai.dispatch.parking";

    /**
     * 声明 AI 改图任务分发交换机。
     *
     * @return 持久化的直连交换机
     */
    @Bean
    public DirectExchange aiTaskExchange() {
        return new DirectExchange(AI_TASK_EXCHANGE, true, false);
    }

    /**
     * 声明分发主队列，消费失败的消息转入停放队列。
     *
     * @return 持久化主队列
     */
    @Bean
    public Queue aiTaskDispatchQueue() {
        return QueueBuilder.durable(AI_TASK_DISPATCH_QUEUE)
                .deadLetterExchange(AI_TASK_EXCHANGE)
                .deadLetterRoutingKey(AI_TASK_PARKING_ROUTING_KEY)
                .build();
    }

    /**
     * 声明消费失败消息的停放队列。
     *
     * @return 持久化停放队列
     */
    @Bean
    public Queue aiTaskParkingQueue() {
        return QueueBuilder.durable(AI_TASK_PARKING_QUEUE).build();
    }

    /**
     * 绑定主队列到分发路由键。
     *
     * @param aiTaskDispatchQueue 主队列
     * @param aiTaskExchange 交换机
     * @return 主队列绑定关系
     */
    @Bean
    public Binding aiTaskDispatchBinding(Queue aiTaskDispatchQueue, DirectExchange aiTaskExchange) {
        return BindingBuilder.bind(aiTaskDispatchQueue).to(aiTaskExchange).with(AI_TASK_DISPATCH_ROUTING_KEY);
    }

    /**
     * 绑定停放队列到停放路由键。
     *
     * @param aiTaskParkingQueue 停放队列
     * @param aiTaskExchange 交换机
     * @return 停放队列绑定关系
     */
    @Bean
    public Binding aiTaskParkingBinding(Queue aiTaskParkingQueue, DirectExchange aiTaskExchange) {
        return BindingBuilder.bind(aiTaskParkingQueue).to(aiTaskExchange).with(AI_TASK_PARKING_ROUTING_KEY);
    }
}
