package top.surqing.seckill.schedule;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import top.surqing.seckill.mapper.SeckillGoodsMapper;
import top.surqing.seckill.service.impl.RedisSeckillPurchaseService;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class V2SeckillWarmupSchedulerTest {

    @Mock
    private SeckillGoodsMapper seckillGoodsMapper;

    @Mock
    private RedisSeckillPurchaseService redisSeckillPurchaseService;

    @Test
    void warmUpUpcomingGoods_shouldWarmEachCandidate() {
        V2SeckillWarmupScheduler scheduler = new V2SeckillWarmupScheduler(seckillGoodsMapper, redisSeckillPurchaseService);
        when(seckillGoodsMapper.selectWarmupCandidateIds(any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(List.of(3001L, 3002L));
        when(redisSeckillPurchaseService.tryWarmUp(3001L)).thenReturn(true);
        when(redisSeckillPurchaseService.tryWarmUp(3002L)).thenReturn(false);

        scheduler.warmUpUpcomingGoods();

        verify(redisSeckillPurchaseService).tryWarmUp(3001L);
        verify(redisSeckillPurchaseService).tryWarmUp(3002L);
    }

    @Test
    void evictExpiredGoodsCache_shouldEvictEachExpiredGoods() {
        V2SeckillWarmupScheduler scheduler = new V2SeckillWarmupScheduler(seckillGoodsMapper, redisSeckillPurchaseService);
        when(seckillGoodsMapper.selectExpiredCacheCandidateIds(any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(List.of(3001L, 3002L, 3003L));

        scheduler.evictExpiredGoodsCache();

        verify(redisSeckillPurchaseService, times(1)).evictGoodsCache(3001L);
        verify(redisSeckillPurchaseService, times(1)).evictGoodsCache(3002L);
        verify(redisSeckillPurchaseService, times(1)).evictGoodsCache(3003L);
    }
}
