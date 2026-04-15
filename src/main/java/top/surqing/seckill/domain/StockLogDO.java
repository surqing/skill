package top.surqing.seckill.domain;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class StockLogDO {

    private Long id;

    private Long seckillGoodsId;

    private String orderNo;

    private Integer changeType;

    private Integer changeCount;

    private Integer beforeStock;

    private Integer afterStock;

    private String bizNo;

    private String remark;

    private LocalDateTime createTime;
}
