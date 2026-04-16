package top.surqing.seckill.vo;

import lombok.Data;

@Data
public class SeckillPurchaseResultVO {

    private String requestStatus;

    private Long seckillGoodsId;

    private Long userId;

    private String clientRequestId;

    private Long orderId;

    private String orderNo;

    private Integer orderStatus;

    private Integer failureCode;

    private String failureMessage;
}
