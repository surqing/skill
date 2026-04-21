package top.surqing.seckill.schedule;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import top.surqing.seckill.common.BizException;
import top.surqing.seckill.mapper.SeckillGoodsMapper;
import top.surqing.seckill.service.impl.RedisMqSeckillPurchaseService;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

@Component
@ConditionalOnProperty(value = "seckill.v3.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class V3SeckillWarmupScheduler {

    private static final Logger log = LoggerFactory.getLogger(V3SeckillWarmupScheduler.class);

    private static final Duration WARMUP_LOOKAHEAD = Duration.ofMinutes(10);
    private static final Duration CACHE_CLEANUP_GRACE = Duration.ofMinutes(10);
    private static final Duration CACHE_CLEANUP_LOOKBACK = Duration.ofHours(1);

    private final SeckillGoodsMapper seckillGoodsMapper;
    private final RedisMqSeckillPurchaseService redisMqSeckillPurchaseService;

    public V3SeckillWarmupScheduler(SeckillGoodsMapper seckillGoodsMapper,
                                    RedisMqSeckillPurchaseService redisMqSeckillPurchaseService) {
        this.seckillGoodsMapper = seckillGoodsMapper;
        this.redisMqSeckillPurchaseService = redisMqSeckillPurchaseService;
    }

    @Scheduled(
            fixedDelayString = "${seckill.v3.scheduler.warmup-delay-ms:30000}",
            initialDelayString = "${seckill.v3.scheduler.warmup-initial-delay-ms:10000}")
    public void warmUpUpcomingGoods() {
        LocalDateTime now = LocalDateTime.now();
        List<Long> candidateIds = seckillGoodsMapper.selectWarmupCandidateIds(now, now.plus(WARMUP_LOOKAHEAD));
        if (candidateIds.isEmpty()) {
            return;
        }

        int warmedCount = 0;
        for (Long goodsId : candidateIds) {
            try {
                if (redisMqSeckillPurchaseService.tryWarmUp(goodsId)) {
                    warmedCount++;
                }
            } catch (BizException ex) {
                log.warn("Failed to warm up v3 seckill goods: goodsId={}, code={}", goodsId, ex.getCode());
            } catch (RuntimeException ex) {
                log.error("Unexpected error while warming up v3 seckill goods: goodsId={}", goodsId, ex);
            }
        }

        if (warmedCount > 0) {
            log.info("V3 warmup scheduler refreshed {} goods cache entries", warmedCount);
        }
    }

    @Scheduled(
            fixedDelayString = "${seckill.v3.scheduler.cleanup-delay-ms:300000}",
            initialDelayString = "${seckill.v3.scheduler.cleanup-initial-delay-ms:60000}")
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
                redisMqSeckillPurchaseService.evictGoodsCache(goodsId);
                evictedCount++;
            } catch (BizException ex) {
                log.warn("Failed to evict expired v3 cache: goodsId={}, code={}", goodsId, ex.getCode());
            } catch (RuntimeException ex) {
                log.error("Unexpected error while evicting expired v3 cache: goodsId={}", goodsId, ex);
            }
        }

        if (evictedCount > 0) {
            log.info("V3 warmup scheduler evicted {} expired cache entries", evictedCount);
        }
    }
}
