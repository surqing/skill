package top.surqing.seckill.support;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RedisAutoRenewLockSupportTest {

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private ScheduledExecutorService renewExecutor;

    @Mock
    private ScheduledFuture<Object> renewFuture;

    @Test
    void tryLock_shouldScheduleWatchdogAndReleaseSafely() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(eq("seckill:v3:goods:1:load-lock"), any(String.class), eq(Duration.ofSeconds(9))))
                .thenReturn(true);
        doReturn(renewFuture).when(renewExecutor)
                .scheduleWithFixedDelay(any(Runnable.class), eq(3000L), eq(3000L), eq(TimeUnit.MILLISECONDS));

        RedisAutoRenewLockSupport support = new RedisAutoRenewLockSupport(stringRedisTemplate, renewExecutor);

        try (RedisAutoRenewLockSupport.RedisAutoRenewLock ignored =
                     support.tryLock("seckill:v3:goods:1:load-lock", Duration.ofSeconds(9))) {
            assertThat(ignored).isNotNull();
        }

        verify(renewExecutor).scheduleWithFixedDelay(any(Runnable.class), eq(3000L), eq(3000L), eq(TimeUnit.MILLISECONDS));
        verify(renewFuture).cancel(false);
        verify(stringRedisTemplate).execute(any(), eq(List.of("seckill:v3:goods:1:load-lock")), any(String.class));
    }

    @Test
    void tryLock_shouldRenewTtlForSameOwner() {
        ArgumentCaptor<Runnable> renewTaskCaptor = ArgumentCaptor.forClass(Runnable.class);
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(eq("seckill:v3:goods:1:warmup-lock"), any(String.class), eq(Duration.ofSeconds(6))))
                .thenReturn(true);
        doReturn(renewFuture).when(renewExecutor)
                .scheduleWithFixedDelay(renewTaskCaptor.capture(), eq(2000L), eq(2000L), eq(TimeUnit.MILLISECONDS));
        when(stringRedisTemplate.execute(any(), eq(List.of("seckill:v3:goods:1:warmup-lock")), any(String.class), eq("6000")))
                .thenReturn(1L);

        RedisAutoRenewLockSupport support = new RedisAutoRenewLockSupport(stringRedisTemplate, renewExecutor);
        RedisAutoRenewLockSupport.RedisAutoRenewLock lock =
                support.tryLock("seckill:v3:goods:1:warmup-lock", Duration.ofSeconds(6));

        assertThat(lock).isNotNull();
        renewTaskCaptor.getValue().run();

        verify(stringRedisTemplate).execute(any(), eq(List.of("seckill:v3:goods:1:warmup-lock")), any(String.class), eq("6000"));
        lock.close();
    }

    @Test
    void tryLock_shouldReturnNullWhenAlreadyLocked() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(eq("seckill:v3:goods:1:valid-ids:load-lock"), any(String.class), eq(Duration.ofSeconds(5))))
                .thenReturn(false);

        RedisAutoRenewLockSupport support = new RedisAutoRenewLockSupport(stringRedisTemplate, renewExecutor);

        RedisAutoRenewLockSupport.RedisAutoRenewLock lock =
                support.tryLock("seckill:v3:goods:1:valid-ids:load-lock", Duration.ofSeconds(5));

        assertThat(lock).isNull();
        verify(renewExecutor, never()).scheduleWithFixedDelay(any(Runnable.class), anyLong(), anyLong(), eq(TimeUnit.MILLISECONDS));
    }
}
