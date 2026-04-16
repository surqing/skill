package top.surqing.seckill.mq;

public class V3NonRetryableConsumeException extends RuntimeException {

    public V3NonRetryableConsumeException(String message) {
        super(message);
    }
}
