package top.surqing.seckill.mq;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import top.surqing.seckill.common.ResultCode;
import top.surqing.seckill.domain.SeckillOrderDO;
import top.surqing.seckill.domain.StockLogDO;
import top.surqing.seckill.domain.UserSeckillRecordDO;
import top.surqing.seckill.mapper.SeckillGoodsMapper;
import top.surqing.seckill.mapper.SeckillOrderMapper;
import top.surqing.seckill.mapper.StockLogMapper;
import top.surqing.seckill.mapper.UserSeckillRecordMapper;

import java.math.BigDecimal;

@Service
public class SeckillOrderCreateDbService {

    private static final int RECORD_STATUS_PENDING = 1;
    private static final int RECORD_STATUS_SUCCESS = 2;
    private static final int RECORD_STATUS_RELEASED = 4;

    private final SeckillGoodsMapper seckillGoodsMapper;
    private final UserSeckillRecordMapper userSeckillRecordMapper;
    private final SeckillOrderMapper seckillOrderMapper;
    private final StockLogMapper stockLogMapper;

    public SeckillOrderCreateDbService(SeckillGoodsMapper seckillGoodsMapper,
                                       UserSeckillRecordMapper userSeckillRecordMapper,
                                       SeckillOrderMapper seckillOrderMapper,
                                       StockLogMapper stockLogMapper) {
        this.seckillGoodsMapper = seckillGoodsMapper;
        this.userSeckillRecordMapper = userSeckillRecordMapper;
        this.seckillOrderMapper = seckillOrderMapper;
        this.stockLogMapper = stockLogMapper;
    }

    @Transactional(rollbackFor = Exception.class)
    public DbProcessResult persistOrder(SeckillOrderCreateMessage message) {
        UserSeckillRecordDO record = buildPendingRecord(message);
        try {
            int inserted = userSeckillRecordMapper.insertPendingRecord(record);
            if (inserted != 1 || record.getId() == null) {
                throw new IllegalStateException("failed to insert v3 user seckill record");
            }
        } catch (DuplicateKeyException ex) {
            UserSeckillRecordDO existing = userSeckillRecordMapper.selectByUserAndGoods(
                    message.getUserId(),
                    message.getSeckillGoodsId());
            if (existing == null || existing.getId() == null) {
                throw ex;
            }
            if (!message.getClientRequestId().equals(existing.getClientRequestId())) {
                return DbProcessResult.failedRelease(ResultCode.REPEAT_PURCHASE);
            }
            if (Integer.valueOf(RECORD_STATUS_SUCCESS).equals(existing.getRecordStatus())
                    && existing.getOrderId() != null) {
                SeckillOrderDO existingOrder = seckillOrderMapper.selectById(existing.getOrderId());
                if (existingOrder == null || existingOrder.getId() == null) {
                    throw new IllegalStateException("v3 success record has missing order");
                }
                return DbProcessResult.success(existingOrder);
            }
            if (!Integer.valueOf(RECORD_STATUS_PENDING).equals(existing.getRecordStatus())) {
                return DbProcessResult.failedRelease(ResultCode.PURCHASE_FAILED);
            }
            record = existing;
        }

        int deductRows = seckillGoodsMapper.deductStock(message.getSeckillGoodsId(), message.getPurchaseQuantity());
        if (deductRows != 1) {
            userSeckillRecordMapper.updateStatus(record.getId(), RECORD_STATUS_RELEASED);
            return DbProcessResult.failedStockEmpty(ResultCode.STOCK_NOT_ENOUGH);
        }

        SeckillOrderDO orderDO = buildOrder(message);
        try {
            int orderInsertRows = seckillOrderMapper.insert(orderDO);
            if (orderInsertRows != 1 || orderDO.getId() == null) {
                throw new IllegalStateException("failed to insert v3 seckill order");
            }
        } catch (DuplicateKeyException ex) {
            SeckillOrderDO existingOrder = seckillOrderMapper.selectByOrderNo(message.getOrderNo());
            if (existingOrder == null || existingOrder.getId() == null) {
                throw ex;
            }
            orderDO = existingOrder;
        }

        StockLogDO stockLogDO = buildStockLog(message, orderDO);
        int stockLogInsertRows = stockLogMapper.insert(stockLogDO);
        if (stockLogInsertRows != 1) {
            throw new IllegalStateException("failed to insert v3 stock log");
        }

        int updateRecordRows = userSeckillRecordMapper.updateToSuccess(record.getId(), orderDO.getId());
        if (updateRecordRows != 1) {
            throw new IllegalStateException("failed to update v3 user seckill record");
        }

        return DbProcessResult.success(orderDO);
    }

    private UserSeckillRecordDO buildPendingRecord(SeckillOrderCreateMessage message) {
        UserSeckillRecordDO record = new UserSeckillRecordDO();
        record.setUserId(message.getUserId());
        record.setActivityId(message.getActivityId());
        record.setSeckillGoodsId(message.getSeckillGoodsId());
        record.setClientRequestId(message.getClientRequestId());
        record.setRecordStatus(RECORD_STATUS_PENDING);
        return record;
    }

    private SeckillOrderDO buildOrder(SeckillOrderCreateMessage message) {
        SeckillOrderDO orderDO = new SeckillOrderDO();
        orderDO.setOrderNo(message.getOrderNo());
        orderDO.setUserId(message.getUserId());
        orderDO.setActivityId(message.getActivityId());
        orderDO.setSeckillGoodsId(message.getSeckillGoodsId());
        orderDO.setProductId(message.getProductId());
        orderDO.setPurchaseQuantity(message.getPurchaseQuantity());
        orderDO.setUnitPrice(message.getSeckillPrice());
        orderDO.setTotalAmount(message.getSeckillPrice().multiply(BigDecimal.valueOf(message.getPurchaseQuantity())));
        orderDO.setOrderStatus(1);
        orderDO.setRemark("seckill v3 mq purchase");
        return orderDO;
    }

    private StockLogDO buildStockLog(SeckillOrderCreateMessage message, SeckillOrderDO orderDO) {
        int afterStock = message.getRemainingStock().intValue();
        int beforeStock = afterStock + message.getPurchaseQuantity();

        StockLogDO stockLogDO = new StockLogDO();
        stockLogDO.setSeckillGoodsId(message.getSeckillGoodsId());
        stockLogDO.setOrderNo(orderDO.getOrderNo());
        stockLogDO.setChangeType(2);
        stockLogDO.setChangeCount(message.getPurchaseQuantity());
        stockLogDO.setBeforeStock(beforeStock);
        stockLogDO.setAfterStock(afterStock);
        stockLogDO.setBizNo(orderDO.getOrderNo());
        stockLogDO.setRemark("seckill v3 mq deduct stock");
        return stockLogDO;
    }

    public record DbProcessResult(ResultType type, SeckillOrderDO orderDO, ResultCode failureCode) {

        static DbProcessResult success(SeckillOrderDO orderDO) {
            return new DbProcessResult(ResultType.SUCCESS, orderDO, null);
        }

        static DbProcessResult failedRelease(ResultCode failureCode) {
            return new DbProcessResult(ResultType.FAILED_RELEASE, null, failureCode);
        }

        static DbProcessResult failedStockEmpty(ResultCode failureCode) {
            return new DbProcessResult(ResultType.FAILED_STOCK_EMPTY, null, failureCode);
        }
    }

    public enum ResultType {
        SUCCESS,
        FAILED_RELEASE,
        FAILED_STOCK_EMPTY
    }
}
