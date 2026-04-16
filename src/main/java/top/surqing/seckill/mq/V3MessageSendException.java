package top.surqing.seckill.mq;

public class V3MessageSendException extends RuntimeException {

    public V3MessageSendException(String message) {
        super(message);
    }

    public V3MessageSendException(String message, Throwable cause) {
        super(message, cause);
    }
}
