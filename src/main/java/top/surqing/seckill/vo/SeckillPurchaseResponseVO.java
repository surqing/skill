package top.surqing.seckill.vo;

import lombok.Data;

@Data
public class SeckillPurchaseResponseVO {

    private String orderNo;
    private Long orderId;
    private Integer orderStatus;

}