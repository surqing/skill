package top.surqing.seckill.domain;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class UserSeckillRecordDO {

    private Long id;

    private Long userId;

    private Long activityId;

    private Long seckillGoodsId;

    private String clientRequestId;

    private Long orderId;

    private Integer recordStatus;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
