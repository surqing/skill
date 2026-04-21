package top.surqing.seckill.mapper;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import top.surqing.seckill.domain.SeckillGoodsDO;
import top.surqing.seckill.vo.SeckillGoodsDetailVO;

import java.time.LocalDateTime;
import java.util.List;

public interface SeckillGoodsMapper {

    SeckillGoodsDO selectById(@Param("id") Long id);

    SeckillGoodsDetailVO selectDetailById(@Param("id") Long id);

    List<Long> selectExistingSeckillGoodsIds();

    @Select("""
            select sg.id
            from seckill_goods sg
                     join product p on sg.product_id = p.id
                     join seckill_activity a on sg.activity_id = a.id
            where sg.start_time >= #{windowStart}
              and sg.start_time < #{windowEnd}
              and sg.end_time > #{windowStart}
              and p.product_status = 1
              and a.activity_status = 2
            order by sg.start_time asc, sg.id asc
            """)
    List<Long> selectWarmupCandidateIds(@Param("windowStart") LocalDateTime windowStart,
                                        @Param("windowEnd") LocalDateTime windowEnd);

    @Select("""
            select sg.id
            from seckill_goods sg
            where sg.end_time > #{endedAfter}
              and sg.end_time <= #{endedBefore}
            order by sg.end_time asc, sg.id asc
            """)
    List<Long> selectExpiredCacheCandidateIds(@Param("endedAfter") LocalDateTime endedAfter,
                                              @Param("endedBefore") LocalDateTime endedBefore);

    int deductStock(@Param("id") Long id, @Param("purchaseQuantity") Integer purchaseQuantity);

    Integer selectAvailableStockById(@Param("id") Long id);
}
