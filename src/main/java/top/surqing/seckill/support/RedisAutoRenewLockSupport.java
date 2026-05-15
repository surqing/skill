package top.surqing.seckill.support;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
public class RedisAutoRenewLockSupport implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(RedisAutoRenewLockSupport.class);
    private static final long MIN_RENEW_INTERVAL_MILLIS = 500L;

    private static final DefaultRedisScript<Long> RENEW_LOCK_SCRIPT = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[2]))
            end
            return 0
            """, Long.class);

    private static final DefaultRedisScript<Long> RELEASE_LOCK_SCRIPT = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);

    private final StringRedisTemplate stringRedisTemplate;
    private final ScheduledExecutorService renewExecutor;

    @Autowired
    public RedisAutoRenewLockSupport(StringRedisTemplate stringRedisTemplate) {
        this(stringRedisTemplate, Executors.newSingleThreadScheduledExecutor(new LockRenewThreadFactory()));
    }

    RedisAutoRenewLockSupport(StringRedisTemplate stringRedisTemplate,
                              ScheduledExecutorService renewExecutor) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.renewExecutor = renewExecutor;
    }

    public RedisAutoRenewLock tryLock(String lockKey, Duration ttl) {
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("ttl must be positive");
        }

        String lockValue = UUID.randomUUID().toString();
        try {
            Boolean locked = stringRedisTemplate.opsForValue().setIfAbsent(lockKey, lockValue, ttl);
            if (!Boolean.TRUE.equals(locked)) {
                return null;
            }
        } catch (RuntimeException ex) {
            log.warn("Failed to acquire Redis lock: {}", lockKey, ex);
            return null;
        }

        RedisAutoRenewLock lock = new RedisAutoRenewLock(lockKey, lockValue, ttl);
        try {
            lock.startRenewal();
            return lock;
        } catch (RuntimeException ex) {
            log.warn("Failed to start Redis lock watchdog: {}", lockKey, ex);
            releaseLock(lockKey, lockValue);
            return null;
        }
    }

    @Override
    public void destroy() {
        renewExecutor.shutdownNow();
    }

    private void releaseLock(String lockKey, String lockValue) {
        try {
            stringRedisTemplate.execute(RELEASE_LOCK_SCRIPT, List.of(lockKey), lockValue);
        } catch (RuntimeException ex) {
            log.warn("Failed to release Redis lock: {}", lockKey, ex);
        }
    }

    public final class RedisAutoRenewLock implements AutoCloseable {

        private final String lockKey;
        private final String lockValue;
        private final Duration ttl;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private volatile ScheduledFuture<?> renewTask;

        private RedisAutoRenewLock(String lockKey, String lockValue, Duration ttl) {
            this.lockKey = lockKey;
            this.lockValue = lockValue;
            this.ttl = ttl;
        }

        private void startRenewal() {
            long renewIntervalMillis = Math.max(MIN_RENEW_INTERVAL_MILLIS, ttl.toMillis() / 3);
            this.renewTask = renewExecutor.scheduleWithFixedDelay(
                    this::renewSafely,
                    renewIntervalMillis,
                    renewIntervalMillis,
                    TimeUnit.MILLISECONDS);
        }

        private void renewSafely() {
            if (closed.get()) {
                return;
            }

            try {
                Long renewed = stringRedisTemplate.execute(
                        RENEW_LOCK_SCRIPT,
                        List.of(lockKey),
                        lockValue,
                        String.valueOf(ttl.toMillis()));
                if (!Long.valueOf(1L).equals(renewed)) {
                    stopRenewingBecauseLockLost();
                }
            } catch (RuntimeException ex) {
                log.warn("Failed to renew Redis lock: {}", lockKey, ex);
            }
        }

        private void stopRenewingBecauseLockLost() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            cancelRenewTask();
            log.warn("Redis lock expired or ownership changed before business completed: {}", lockKey);
        }

        private void cancelRenewTask() {
            ScheduledFuture<?> future = renewTask;
            if (future != null) {
                future.cancel(false);
            }
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            cancelRenewTask();
            releaseLock(lockKey, lockValue);
        }
    }

    private static final class LockRenewThreadFactory implements ThreadFactory {

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "redis-lock-watchdog");
            thread.setDaemon(true);
            return thread;
        }
    }
}
