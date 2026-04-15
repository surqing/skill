package top.surqing.seckill.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;


@Data
public class SeckillGoodsDetailVO {

    private Long seckillGoodsId;
    private Long activityId;
    private Long productId;

    private String productName;
    private String productTitle;
    private String coverImage;

    private BigDecimal originalPrice;
    private BigDecimal seckillPrice;

    private Integer seckillStock;
    private Integer availableStock;
    private Integer limitPerUser;

    private String activityName;
    private String activityDesc;

    private LocalDateTime startTime;
    private LocalDateTime endTime;

    private Integer goodsStatus;
    private Integer activityStatus;
    private Integer productStatus;

    private Boolean canPurchase;
    private String purchaseDisabledReason;
}