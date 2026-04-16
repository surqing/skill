package top.surqing.seckill.common;

import lombok.Getter;

@Getter
public enum ResultCode {

    // ===== 成功 =====
    SUCCESS(0, "success"),

    // ===== 100xx：通用请求错误 =====
    INVALID_PARAM(10001, "请求参数非法"),
    PARAM_MISSING(10002, "请求参数缺失"),
    PARAM_TYPE_MISMATCH(10003, "请求参数类型错误"),
    UNSUPPORTED_PURCHASE_QUANTITY(10004, "当前仅支持单件抢购"),
    REQUEST_ID_MISSING(10005, "请求幂等号不能为空"),

    // ===== 200xx：商品 / 活动 / 秒杀资格错误 =====
    GOODS_NOT_FOUND(20001, "秒杀商品不存在"),
    STOCK_NOT_ENOUGH(20002, "库存不足"),
    PRODUCT_OFFLINE(20003, "商品当前已下架"),
    ACTIVITY_NOT_STARTED(20004, "活动未开始"),
    ACTIVITY_ENDED(20005, "活动已结束"),
    GOODS_UNAVAILABLE(20006, "秒杀商品当前不可用"),
    ACTIVITY_UNAVAILABLE(20007, "秒杀活动当前不可用"),
    ACTIVITY_NOT_FOUND(20008, "秒杀活动不存在"),
    PRODUCT_NOT_FOUND(20009, "商品不存在"),
    TIME_CONFIG_INVALID(20010, "活动时间配置异常"),

    // ===== 300xx：用户抢购行为错误 =====
    REPEAT_PURCHASE(30001, "请勿重复抢购"),
    EXCEED_LIMIT_PER_USER(30002, "已超过单人限购数量"),
    REQUEST_DUPLICATED(30003, "重复请求，请勿重复提交"),
    USER_RECORD_STATUS_INVALID(30004, "用户抢购记录状态异常"),
    PURCHASE_REQUEST_NOT_FOUND(30005, "抢购请求不存在"),
    PURCHASE_FAILED(30006, "抢购请求处理失败"),

    // ===== 400xx：订单相关错误 =====
    ORDER_CREATE_FAILED(40001, "订单创建失败"),
    ORDER_NOT_FOUND(40002, "订单不存在"),
    ORDER_STATUS_INVALID(40003, "订单状态非法"),

    // ===== 500xx：库存与业务链路一致性错误 =====
    DEDUCT_STOCK_FAILED(50001, "库存扣减失败"),
    USER_RECORD_CREATE_FAILED(50002, "抢购记录创建失败"),
    USER_RECORD_UPDATE_FAILED(50003, "抢购记录更新失败"),
    STOCK_LOG_CREATE_FAILED(50004, "库存流水写入失败"),

    // ===== 600xx： 缓存问题 =====
    CACHE_WARM_UP_FAILED(60001, "缓存预热失败"),

    // ===== 700xx：消息队列问题 =====
    MQ_SEND_FAILED(70001, "抢购消息发送失败"),

    // ===== 900xx：系统与配置错误 =====
    CONFIGURATION_ERROR(90001, "系统配置异常"),
    DATABASE_ERROR(90002, "数据库异常"),
    INTERNAL_ERROR(90099, "系统异常");

    private final Integer code;
    private final String message;

    ResultCode(Integer code, String message) {
        this.code = code;
        this.message = message;
    }
}
