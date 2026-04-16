package top.surqing.seckill.mq;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import top.surqing.seckill.common.ResultCode;
import top.surqing.seckill.domain.SeckillOrderDO;
import top.surqing.seckill.mapper.SeckillOrderMapper;
import top.surqing.seckill.service.impl.RedisMqSeckillPurchaseService;

import java.util.Objects;

@Component
public class SeckillOrderCreateProcessor {

    private static final Logger log = LoggerFactory.getLogger(SeckillOrderCreateProcessor.class);

    private final RedisMqSeckillPurchaseService redisMqSeckillPurchaseService;
    private final SeckillOrderCreateDbService dbService;
    private final SeckillOrderMapper seckillOrderMapper;

    public SeckillOrderCreateProcessor(RedisMqSeckillPurchaseService redisMqSeckillPurchaseService,
                                       SeckillOrderCreateDbService dbService,
                                       SeckillOrderMapper seckillOrderMapper) {
        this.redisMqSeckillPurchaseService = redisMqSeckillPurchaseService;
        this.dbService = dbService;
        this.seckillOrderMapper = seckillOrderMapper;
    }

    public void process(SeckillOrderCreateMessage message) {
        validateMessage(message);

        RedisMqSeckillPurchaseService.PurchaseState state =
                redisMqSeckillPurchaseService.readPurchaseState(message.getSeckillGoodsId(), message.getUserId());
        if (state == null) {
            SeckillOrderDO existingOrder = seckillOrderMapper.selectByOrderNo(message.getOrderNo());
            if (existingOrder != null && existingOrder.getId() != null) {
                redisMqSeckillPurchaseService.markRedisPurchaseSuccess(message, existingOrder);
            } else {
                log.warn("Skip v3 message because Redis pending state is missing: messageId={}, goodsId={}, userId={}",
                        message.getMessageId(), message.getSeckillGoodsId(), message.getUserId());
            }
            return;
        }
        if (!message.getClientRequestId().equals(state.clientRequestId())) {
            log.warn("Skip v3 message because Redis clientRequestId differs: messageId={}, goodsId={}, userId={}",
                    message.getMessageId(), message.getSeckillGoodsId(), message.getUserId());
            return;
        }
        if ("SUCCESS".equals(state.status()) || "FAILED".equals(state.status())) {
            return;
        }
        if (!"PENDING".equals(state.status())) {
            log.warn("Skip v3 message because Redis state is not pending: messageId={}, state={}", message.getMessageId(), state.status());
            return;
        }

        SeckillOrderCreateDbService.DbProcessResult result = dbService.persistOrder(message);
        switch (result.type()) {
            case SUCCESS -> redisMqSeckillPurchaseService.markRedisPurchaseSuccess(message, result.orderDO());
            case FAILED_RELEASE -> redisMqSeckillPurchaseService.markRedisPurchaseFailedAndRelease(message, result.failureCode());
            case FAILED_STOCK_EMPTY -> redisMqSeckillPurchaseService.markRedisPurchaseFailedStockEmpty(message, result.failureCode());
        }
    }

    public void compensateDeadLetter(SeckillOrderCreateMessage message) {
        validateMessage(message);

        SeckillOrderDO existingOrder = seckillOrderMapper.selectByOrderNo(message.getOrderNo());
        if (existingOrder != null && existingOrder.getId() != null) {
            redisMqSeckillPurchaseService.markRedisPurchaseSuccess(message, existingOrder);
            return;
        }

        redisMqSeckillPurchaseService.markRedisPurchaseFailedAndRelease(message, ResultCode.PURCHASE_FAILED);
    }

    private void validateMessage(SeckillOrderCreateMessage message) {
        if (message == null
                || !Objects.equals(message.getMessageVersion(), 1)
                || message.getMessageId() == null
                || message.getMessageId().isBlank()
                || message.getOrderNo() == null
                || message.getOrderNo().isBlank()
                || message.getSeckillGoodsId() == null
                || message.getUserId() == null
                || message.getClientRequestId() == null
                || message.getClientRequestId().isBlank()
                || message.getPurchaseQuantity() == null
                || message.getPurchaseQuantity() != 1
                || message.getActivityId() == null
                || message.getProductId() == null
                || message.getSeckillPrice() == null
                || message.getRemainingStock() == null
                || message.getAcceptedAt() == null) {
            throw new V3NonRetryableConsumeException("Invalid v3 order create message");
        }
    }
}
