package top.surqing.seckill.mq;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
public class SeckillOrderCreateMessage {

    private Integer messageVersion;

    private String messageId;

    private String orderNo;

    private Long seckillGoodsId;

    private Long userId;

    private String clientRequestId;

    private Integer purchaseQuantity;

    private Long activityId;

    private Long productId;

    private BigDecimal seckillPrice;

    private Long remainingStock;

    private LocalDateTime acceptedAt;
}
