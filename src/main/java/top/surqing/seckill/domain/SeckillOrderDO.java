package top.surqing.seckill.domain;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
public class SeckillOrderDO {

    private Long id;

    private String orderNo;

    private Long userId;

    private Long activityId;

    private Long seckillGoodsId;

    private Long productId;

    private Integer purchaseQuantity;

    private BigDecimal unitPrice;

    private BigDecimal totalAmount;

    private Integer orderStatus;

    private String remark;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
