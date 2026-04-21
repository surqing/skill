package top.surqing.seckill.schedule;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import top.surqing.seckill.mapper.SeckillGoodsMapper;
import top.surqing.seckill.service.impl.RedisMqSeckillPurchaseService;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class V3SeckillWarmupSchedulerTest {

    @Mock
    private SeckillGoodsMapper seckillGoodsMapper;

    @Mock
    private RedisMqSeckillPurchaseService redisMqSeckillPurchaseService;

    @Test
    void warmUpUpcomingGoods_shouldWarmEachCandidate() {
        V3SeckillWarmupScheduler scheduler = new V3SeckillWarmupScheduler(seckillGoodsMapper, redisMqSeckillPurchaseService);
        when(seckillGoodsMapper.selectWarmupCandidateIds(any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(List.of(3001L, 3002L));
        when(redisMqSeckillPurchaseService.tryWarmUp(3001L)).thenReturn(true);
        when(redisMqSeckillPurchaseService.tryWarmUp(3002L)).thenReturn(false);

        scheduler.warmUpUpcomingGoods();

        verify(redisMqSeckillPurchaseService).tryWarmUp(3001L);
        verify(redisMqSeckillPurchaseService).tryWarmUp(3002L);
    }

    @Test
    void evictExpiredGoodsCache_shouldEvictEachExpiredGoods() {
        V3SeckillWarmupScheduler scheduler = new V3SeckillWarmupScheduler(seckillGoodsMapper, redisMqSeckillPurchaseService);
        when(seckillGoodsMapper.selectExpiredCacheCandidateIds(any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(List.of(3001L, 3002L, 3003L));

        scheduler.evictExpiredGoodsCache();

        verify(redisMqSeckillPurchaseService, times(1)).evictGoodsCache(3001L);
        verify(redisMqSeckillPurchaseService, times(1)).evictGoodsCache(3002L);
        verify(redisMqSeckillPurchaseService, times(1)).evictGoodsCache(3003L);
    }
}
