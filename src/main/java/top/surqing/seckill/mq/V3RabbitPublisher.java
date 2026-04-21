package top.surqing.seckill.mq;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
public class V3RabbitPublisher {

    private static final Duration CONFIRM_TIMEOUT = Duration.ofSeconds(3);

    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private final Map<String, ReturnedMessage> returnedMessages = new ConcurrentHashMap<>();

    public V3RabbitPublisher(RabbitTemplate rabbitTemplate, ObjectMapper objectMapper) {
        this.rabbitTemplate = rabbitTemplate;
        this.objectMapper = objectMapper;
        this.rabbitTemplate.setMandatory(true); // 无法路由的消息返回给生产者
        this.rabbitTemplate.setReturnsCallback(returned -> { // 消息回退机制
            String correlationId = returned.getMessage().getMessageProperties().getCorrelationId();
            if (correlationId != null) {
                returnedMessages.put(correlationId, returned);
            }
        });
    }

    public void sendOrderCreate(SeckillOrderCreateMessage payload) {
        validatePayload(payload);

        String body = serialize(payload);
        CorrelationData correlationData = new CorrelationData(payload.getMessageId());

        try {
            rabbitTemplate.convertAndSend(
                    SeckillV3RabbitConfig.EXCHANGE,
                    SeckillV3RabbitConfig.ORDER_CREATE_ROUTING_KEY,
                    body,
                    message -> {
                        message.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT); // 持久化，要求 MQ 尽量落盘 ≠ 绝对不丢
                        message.getMessageProperties().setContentType("application/json"); // body 类型
                        message.getMessageProperties().setContentEncoding(StandardCharsets.UTF_8.name());
                        message.getMessageProperties().setMessageId(payload.getMessageId()); // Msg ID
                        message.getMessageProperties().setCorrelationId(payload.getMessageId()); // 回执 ID = Msg ID
                        return message;
                    },
                    correlationData);

            CorrelationData.Confirm confirm = correlationData.getFuture() // 发完之后，在当前线程同步等待 Broker 的 confirm 回执。
                    .get(CONFIRM_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            ReturnedMessage returned = returnedMessages.remove(payload.getMessageId()); // 确认消息是否被退回，为什么收到 Broker 的 confirm 之后还要确认消息是否被退回？
            // 假设：
            //
            //exchange 名字对
            //broker 正常
            //routingKey 写错了
            //队列绑定不存在
            //
            //可能会发生什么？
            //
            //生产者把消息发给 exchange
            //exchange 确实收到了
            //所以 confirm 是 ack=true
            //但是 exchange 找不到匹配队列
            //因为 mandatory=true，所以消息被 return
            //于是 returnsCallback 被触发
            //这段代码把 return 结果存进 returnedMessages
            //主线程发送后再检查 Map，发现这条消息被 return 了
            //抛出异常，告诉业务层：这条消息其实没有真正投递成功

            if (returned != null) { // 收到 消息退回
                throw new V3MessageSendException("RabbitMQ returned v3 order message: " + returned.getReplyText());
            }
            if (!confirm.isAck()) { // Broker 未正常确认
                String reason = confirm.getReason() == null ? "unknown" : confirm.getReason();
                throw new V3MessageSendException("RabbitMQ nacked v3 order message: " + reason);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new V3MessageSendException("Interrupted while waiting RabbitMQ confirm", ex);
        } catch (ExecutionException | TimeoutException ex) {
            returnedMessages.remove(payload.getMessageId());
            throw new V3MessageSendException("Failed to confirm v3 order message", ex);
        } catch (RuntimeException ex) {
            returnedMessages.remove(payload.getMessageId());
            if (ex instanceof V3MessageSendException) {
                throw ex;
            }
            throw new V3MessageSendException("Failed to send v3 order message", ex);
        }
    }

    private String serialize(SeckillOrderCreateMessage payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new V3MessageSendException("Failed to serialize v3 order message", ex);
        }
    }

    private void validatePayload(SeckillOrderCreateMessage payload) {
        if (payload == null
                || payload.getMessageId() == null
                || payload.getOrderNo() == null
                || payload.getSeckillGoodsId() == null
                || payload.getUserId() == null
                || payload.getClientRequestId() == null
                || payload.getPurchaseQuantity() == null
                || payload.getActivityId() == null
                || payload.getProductId() == null
                || payload.getSeckillPrice() == null
                || payload.getRemainingStock() == null
                || payload.getAcceptedAt() == null
                || !Objects.equals(payload.getMessageVersion(), 1)) {
            throw new V3MessageSendException("Invalid v3 order message payload");
        }
    }
}
