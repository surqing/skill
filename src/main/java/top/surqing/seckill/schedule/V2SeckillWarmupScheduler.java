package top.surqing.seckill.schedule;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import top.surqing.seckill.common.BizException;
import top.surqing.seckill.mapper.SeckillGoodsMapper;
import top.surqing.seckill.service.impl.RedisSeckillPurchaseService;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

@Component
@ConditionalOnProperty(value = "seckill.v2.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class V2SeckillWarmupScheduler {

    private static final Logger log = LoggerFactory.getLogger(V2SeckillWarmupScheduler.class);

    private static final Duration WARMUP_LOOKAHEAD = Duration.ofMinutes(10);
    private static final Duration CACHE_CLEANUP_GRACE = Duration.ofMinutes(10);
    private static final Duration CACHE_CLEANUP_LOOKBACK = Duration.ofHours(1);

    private final SeckillGoodsMapper seckillGoodsMapper;
    private final RedisSeckillPurchaseService redisSeckillPurchaseService;

    public V2SeckillWarmupScheduler(SeckillGoodsMapper seckillGoodsMapper,
                                    RedisSeckillPurchaseService redisSeckillPurchaseService) {
        this.seckillGoodsMapper = seckillGoodsMapper;
        this.redisSeckillPurchaseService = redisSeckillPurchaseService;
    }

    @Scheduled(
            fixedDelayString = "${seckill.v2.scheduler.warmup-delay-ms:30000}",
            initialDelayString = "${seckill.v2.scheduler.warmup-initial-delay-ms:10000}")
    public void warmUpUpcomingGoods() {
        LocalDateTime now = LocalDateTime.now();
        List<Long> candidateIds = seckillGoodsMapper.selectWarmupCandidateIds(now, now.plus(WARMUP_LOOKAHEAD));
        if (candidateIds.isEmpty()) {
            return;
        }

        int warmedCount = 0;
        for (Long goodsId : candidateIds) {
            try {
                if (redisSeckillPurchaseService.tryWarmUp(goodsId)) {
                    warmedCount++;
                }
            } catch (BizException ex) {
                log.warn("Failed to warm up v2 seckill goods: goodsId={}, code={}", goodsId, ex.getCode());
            } catch (RuntimeException ex) {
                log.error("Unexpected error while warming up v2 seckill goods: goodsId={}", goodsId, ex);
            }
        }

        if (warmedCount > 0) {
            log.info("V2 warmup scheduler refreshed {} goods cache entries", warmedCount);
        }
    }

    @Scheduled(
            fixedDelayString = "${seckill.v2.scheduler.cleanup-delay-ms:300000}",
            initialDelayString = "${seckill.v2.scheduler.cleanup-initial-delay-ms:60000}")
    public void evictExpiredGoodsCache() {
        LocalDateTime endedBefore = LocalDateTime.now().minus(CACHE_CLEANUP_GRACE);
        LocalDateTime endedAfter = endedBefore.minus(CACHE_CLEANUP_LOOKBACK);
        List<Long> expiredGoodsIds = seckillGoodsMapper.selectExpiredCacheCandidateIds(endedAfter, endedBefore);
        if (expiredGoodsIds.isEmpty()) {
            return;
        }

        int evictedCount = 0;
        for (Long goodsId : expiredGoodsIds) {
            try {
                redisSeckillPurchaseService.evictGoodsCache(goodsId);
                evictedCount++;
            } catch (BizException ex) {
                log.warn("Failed to evict expired v2 cache: goodsId={}, code={}", goodsId, ex.getCode());
            } catch (RuntimeException ex) {
                log.error("Unexpected error while evicting expired v2 cache: goodsId={}", goodsId, ex);
            }
        }

        if (evictedCount > 0) {
            log.info("V2 warmup scheduler evicted {} expired cache entries", evictedCount);
        }
    }
}
