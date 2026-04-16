package top.surqing.seckill.mq;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import top.surqing.seckill.common.ResultCode;
import top.surqing.seckill.domain.SeckillOrderDO;
import top.surqing.seckill.mapper.SeckillOrderMapper;
import top.surqing.seckill.service.impl.RedisMqSeckillPurchaseService;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SeckillOrderCreateProcessorTest {

    @Mock
    private RedisMqSeckillPurchaseService redisMqSeckillPurchaseService;

    @Mock
    private SeckillOrderCreateDbService dbService;

    @Mock
    private SeckillOrderMapper seckillOrderMapper;

    @InjectMocks
    private SeckillOrderCreateProcessor processor;

    @Test
    void process_shouldSkipGhostMessageWhenRedisPendingStateIsMissing() {
        SeckillOrderCreateMessage message = buildMessage();
        when(redisMqSeckillPurchaseService.readPurchaseState(3001L, 9001L)).thenReturn(null);
        when(seckillOrderMapper.selectByOrderNo("SKV3TEST")).thenReturn(null);

        processor.process(message);

        verify(dbService, never()).persistOrder(message);
        verify(redisMqSeckillPurchaseService, never()).markRedisPurchaseFailedAndRelease(message, ResultCode.PURCHASE_FAILED);
    }

    @Test
    void process_shouldPersistAndMarkSuccessWhenRedisStateIsPending() {
        SeckillOrderCreateMessage message = buildMessage();
        SeckillOrderDO orderDO = new SeckillOrderDO();
        orderDO.setId(20L);
        orderDO.setOrderNo("SKV3TEST");
        orderDO.setOrderStatus(1);

        when(redisMqSeckillPurchaseService.readPurchaseState(3001L, 9001L))
                .thenReturn(new RedisMqSeckillPurchaseService.PurchaseState("PENDING", "req-001", null, null, null, null, null));
        when(dbService.persistOrder(message)).thenReturn(SeckillOrderCreateDbService.DbProcessResult.success(orderDO));

        processor.process(message);

        verify(dbService).persistOrder(message);
        verify(redisMqSeckillPurchaseService).markRedisPurchaseSuccess(message, orderDO);
    }

    private SeckillOrderCreateMessage buildMessage() {
        SeckillOrderCreateMessage message = new SeckillOrderCreateMessage();
        message.setMessageVersion(1);
        message.setMessageId("msg-001");
        message.setOrderNo("SKV3TEST");
        message.setSeckillGoodsId(3001L);
        message.setUserId(9001L);
        message.setClientRequestId("req-001");
        message.setPurchaseQuantity(1);
        message.setActivityId(2001L);
        message.setProductId(1001L);
        message.setSeckillPrice(new BigDecimal("4999.00"));
        message.setRemainingStock(99L);
        message.setAcceptedAt(LocalDateTime.now());
        return message;
    }
}
