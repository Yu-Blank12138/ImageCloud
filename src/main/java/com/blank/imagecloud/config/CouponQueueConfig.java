package com.blank.imagecloud.config;

import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 抢券使用独立队列与消费参数，不改变图片索引和 AI 任务的投递与确认方式。 */
@Configuration(proxyBeanMethods = false)
public class CouponQueueConfig {

    public static final String EXCHANGE = "imagecloud.coupon.exchange";
    public static final String CLAIM = "imagecloud.coupon.claim";
    public static final String RETRY = CLAIM + ".retry";
    private static final String PARKING = CLAIM + ".parking";

    /**
     * 主队列拒绝的消息保留在停放队列，补偿任务核对数据库后通过延迟队列补投。
     *
     * @return 抢券交换机、持久化队列和对应路由
     */
    @Bean
    public Declarables couponQueues() {
        DirectExchange exchange = new DirectExchange(EXCHANGE, true, false);
        Queue main = QueueBuilder.durable(CLAIM).deadLetterExchange(EXCHANGE).deadLetterRoutingKey(PARKING).build();
        Queue retry = QueueBuilder.durable(RETRY).ttl(5000).deadLetterExchange(EXCHANGE).deadLetterRoutingKey(CLAIM).build();
        Queue parking = QueueBuilder.durable(PARKING).build();
        return new Declarables(exchange, main, retry, parking,
                BindingBuilder.bind(main).to(exchange).with(CLAIM),
                BindingBuilder.bind(retry).to(exchange).with(RETRY),
                BindingBuilder.bind(parking).to(exchange).with(PARKING));
    }

    /**
     * 将同批消息交给发券监听器，监听器正常返回后由容器确认消费。
     *
     * @param connectionFactory 项目共用的 RabbitMQ 连接工厂
     * @return 仅抢券使用的批量监听器工厂
     */
    @Bean
    public SimpleRabbitListenerContainerFactory couponListenerFactory(ConnectionFactory connectionFactory) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setConcurrentConsumers(4);
        factory.setMaxConcurrentConsumers(8);
        factory.setPrefetchCount(50);
        factory.setBatchSize(50);
        factory.setConsumerBatchEnabled(true);
        factory.setBatchListener(true);
        factory.setReceiveTimeout(50L);
        factory.setBatchReceiveTimeout(50L);
        factory.setDefaultRequeueRejected(false);
        return factory;
    }
}
