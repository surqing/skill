package top.surqing.seckill.mq;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class SeckillV3RabbitConfig {

    public static final String EXCHANGE = "seckill.v3.exchange";
    public static final String ORDER_CREATE_QUEUE = "seckill.v3.order.create.queue";
    public static final String ORDER_CREATE_ROUTING_KEY = "seckill.v3.order.create";
    public static final String DLX = "seckill.v3.dlx";
    public static final String ORDER_CREATE_DLQ = "seckill.v3.order.create.dlq";
    public static final String ORDER_CREATE_DLQ_ROUTING_KEY = "seckill.v3.order.create.dlq";

    @Bean
    public DirectExchange seckillV3Exchange() {
        return ExchangeBuilder.directExchange(EXCHANGE).durable(true).build();
    }

    @Bean
    public DirectExchange seckillV3Dlx() {
        return ExchangeBuilder.directExchange(DLX).durable(true).build();
    }

    @Bean
    public Queue seckillV3OrderCreateQueue() {
        return QueueBuilder.durable(ORDER_CREATE_QUEUE)
                .deadLetterExchange(DLX)
                .deadLetterRoutingKey(ORDER_CREATE_DLQ_ROUTING_KEY)
                .build();
    }

    @Bean
    public Queue seckillV3OrderCreateDlq() {
        return QueueBuilder.durable(ORDER_CREATE_DLQ).build();
    }

    @Bean
    public Binding seckillV3OrderCreateBinding(Queue seckillV3OrderCreateQueue,
                                               DirectExchange seckillV3Exchange) {
        return BindingBuilder.bind(seckillV3OrderCreateQueue)
                .to(seckillV3Exchange)
                .with(ORDER_CREATE_ROUTING_KEY);
    }

    @Bean
    public Binding seckillV3OrderCreateDlqBinding(Queue seckillV3OrderCreateDlq,
                                                  DirectExchange seckillV3Dlx) {
        return BindingBuilder.bind(seckillV3OrderCreateDlq)
                .to(seckillV3Dlx)
                .with(ORDER_CREATE_DLQ_ROUTING_KEY);
    }
}
