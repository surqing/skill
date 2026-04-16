package top.surqing.seckill.mq;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

@Component
public class SeckillOrderCreateListener {

    private static final Logger log = LoggerFactory.getLogger(SeckillOrderCreateListener.class);
    private static final int MAX_ATTEMPTS = 3;

    private final ObjectMapper objectMapper;
    private final SeckillOrderCreateProcessor processor;

    public SeckillOrderCreateListener(ObjectMapper objectMapper, SeckillOrderCreateProcessor processor) {
        this.objectMapper = objectMapper;
        this.processor = processor;
    }

    @RabbitListener(queues = SeckillV3RabbitConfig.ORDER_CREATE_QUEUE)
    public void onOrderCreateMessage(Message rawMessage, Channel channel) throws IOException {
        long deliveryTag = rawMessage.getMessageProperties().getDeliveryTag();
        SeckillOrderCreateMessage message;
        try {
            message = deserialize(rawMessage);
        } catch (RuntimeException ex) {
            log.error("Reject invalid v3 order message to DLQ", ex);
            channel.basicReject(deliveryTag, false);
            return;
        }

        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                processor.process(message);
                channel.basicAck(deliveryTag, false);
                return;
            } catch (V3NonRetryableConsumeException ex) {
                log.warn("Ack non-retryable v3 order message: messageId={}, reason={}", message.getMessageId(), ex.getMessage());
                channel.basicAck(deliveryTag, false);
                return;
            } catch (RuntimeException ex) {
                if (attempt >= MAX_ATTEMPTS) {
                    log.error("Reject v3 order message to DLQ after retries: messageId={}, goodsId={}, userId={}, clientRequestId={}",
                            message.getMessageId(),
                            message.getSeckillGoodsId(),
                            message.getUserId(),
                            message.getClientRequestId(),
                            ex);
                    channel.basicReject(deliveryTag, false);
                    return;
                }
                sleepQuietly(Duration.ofMillis(100L * attempt * attempt));
            }
        }
    }

    @RabbitListener(queues = SeckillV3RabbitConfig.ORDER_CREATE_DLQ)
    public void onOrderCreateDeadLetter(Message rawMessage, Channel channel) throws IOException {
        long deliveryTag = rawMessage.getMessageProperties().getDeliveryTag();
        SeckillOrderCreateMessage message;
        try {
            message = deserialize(rawMessage);
        } catch (RuntimeException ex) {
            log.error("Ack invalid v3 dead-letter message because it cannot be compensated", ex);
            channel.basicAck(deliveryTag, false);
            return;
        }

        try {
            processor.compensateDeadLetter(message);
            channel.basicAck(deliveryTag, false);
        } catch (RuntimeException ex) {
            log.error("Failed to compensate v3 dead-letter message, keep it in DLQ: messageId={}, goodsId={}, userId={}, clientRequestId={}",
                    message.getMessageId(),
                    message.getSeckillGoodsId(),
                    message.getUserId(),
                    message.getClientRequestId(),
                    ex);
            channel.basicNack(deliveryTag, false, true);
        }
    }

    private SeckillOrderCreateMessage deserialize(Message rawMessage) {
        try {
            String body = new String(rawMessage.getBody(), StandardCharsets.UTF_8);
            return objectMapper.readValue(body, SeckillOrderCreateMessage.class);
        } catch (IOException ex) {
            throw new V3NonRetryableConsumeException("Failed to deserialize v3 order message");
        }
    }

    private void sleepQuietly(Duration duration) {
        try {
            Thread.sleep(duration.toMillis());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
