package top.surqing.seckill.service.impl;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.dao.DuplicateKeyException;
import top.surqing.seckill.common.BizException;
import top.surqing.seckill.common.ResultCode;
import top.surqing.seckill.domain.SeckillOrderDO;
import top.surqing.seckill.domain.SeckillGoodsDO;
import top.surqing.seckill.domain.StockLogDO;
import top.surqing.seckill.domain.UserSeckillRecordDO;
import top.surqing.seckill.dto.SeckillPurchaseRequestDTO;
import top.surqing.seckill.mapper.SeckillGoodsMapper;
import top.surqing.seckill.mapper.SeckillOrderMapper;
import top.surqing.seckill.mapper.StockLogMapper;
import top.surqing.seckill.mapper.UserSeckillRecordMapper;
import top.surqing.seckill.service.SeckillGoodsService;
import top.surqing.seckill.vo.SeckillGoodsDetailVO;
import top.surqing.seckill.vo.SeckillPurchaseResponseVO;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Service
public class SeckillGoodsServiceImpl implements SeckillGoodsService {

    private final SeckillGoodsMapper seckillGoodsMapper;
    private final UserSeckillRecordMapper userSeckillRecordMapper;
    private final SeckillOrderMapper seckillOrderMapper;
    private final StockLogMapper stockLogMapper;


    public SeckillGoodsServiceImpl(SeckillGoodsMapper seckillGoodsMapper,
                                   UserSeckillRecordMapper userSeckillRecordMapper,
                                   SeckillOrderMapper seckillOrderMapper,
                                   StockLogMapper stockLogMapper) {
        this.seckillGoodsMapper = seckillGoodsMapper;
        this.userSeckillRecordMapper = userSeckillRecordMapper;
        this.seckillOrderMapper = seckillOrderMapper;
        this.stockLogMapper = stockLogMapper;
    }

    @Override
    public SeckillGoodsDO getById(Long id) {
        SeckillGoodsDO goods = seckillGoodsMapper.selectById(id);
        if (goods == null) {
            throw new BizException(ResultCode.GOODS_NOT_FOUND, HttpStatus.NOT_FOUND);
        }
        return goods;
    }

    @Override
    public SeckillGoodsDetailVO getDetailById(Long id) {
        SeckillGoodsDetailVO goodsDetail = seckillGoodsMapper.selectDetailById(id);
        if (goodsDetail == null) {
            throw new BizException(ResultCode.GOODS_NOT_FOUND, HttpStatus.NOT_FOUND);
        }

        PurchaseAvailability purchaseAvailability = calculatePurchaseAvailability(goodsDetail);
        goodsDetail.setCanPurchase(purchaseAvailability.canPurchase());
        goodsDetail.setPurchaseDisabledReason(purchaseAvailability.errorCode() == null
                ? null
                : purchaseAvailability.errorCode().getMessage());

        return goodsDetail;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SeckillPurchaseResponseVO purchase(Long id, SeckillPurchaseRequestDTO requestDTO) {
        // 先占位防重，再扣库存、建订单、写库存流水，最后把占位记录更新为下单成功。
        SeckillGoodsDetailVO goodsDetailVO = seckillGoodsMapper.selectDetailById(id);
        if (goodsDetailVO == null) {
            throw new BizException(ResultCode.GOODS_NOT_FOUND, HttpStatus.NOT_FOUND);
        }

        if (requestDTO.getClientRequestId() == null || requestDTO.getClientRequestId().isBlank()) {
            throw new BizException(ResultCode.REQUEST_ID_MISSING, HttpStatus.BAD_REQUEST);
        }

        if (!Integer.valueOf(1).equals(requestDTO.getPurchaseQuantity())) {
            throw new BizException(ResultCode.UNSUPPORTED_PURCHASE_QUANTITY, HttpStatus.BAD_REQUEST);
        }

        PurchaseAvailability availability = calculatePurchaseAvailability(goodsDetailVO);
        if (!availability.canPurchase()) {
            throw new BizException(availability.errorCode(), resolveHttpStatus(availability.errorCode()));
        }

        if (requestDTO.getPurchaseQuantity() > goodsDetailVO.getLimitPerUser()) {
            throw new BizException(ResultCode.EXCEED_LIMIT_PER_USER, HttpStatus.OK);
        }

        UserSeckillRecordDO userSeckillRecord = buildPendingRecord(goodsDetailVO, requestDTO);
        try {
            int insertRecord = userSeckillRecordMapper.insertPendingRecord(userSeckillRecord);
            if (insertRecord != 1) {
                throw new BizException(ResultCode.USER_RECORD_CREATE_FAILED, HttpStatus.INTERNAL_SERVER_ERROR);
            }
        } catch (DuplicateKeyException ex) {
            return handleDuplicatePurchase(goodsDetailVO, requestDTO);
        }

        if (userSeckillRecord.getId() == null) {
            throw new BizException(ResultCode.USER_RECORD_CREATE_FAILED, HttpStatus.INTERNAL_SERVER_ERROR);
        }

        // 扣库存
        int deductRows = seckillGoodsMapper.deductStock(goodsDetailVO.getSeckillGoodsId(), requestDTO.getPurchaseQuantity());
        if (deductRows != 1) {
            throw new BizException(ResultCode.STOCK_NOT_ENOUGH, HttpStatus.OK);
        }

        Integer currentAvailableStock = seckillGoodsMapper.selectAvailableStockById(goodsDetailVO.getSeckillGoodsId());
        if (currentAvailableStock == null) {
            throw new BizException(ResultCode.DEDUCT_STOCK_FAILED, HttpStatus.INTERNAL_SERVER_ERROR);
        }

        // 生成订单
        SeckillOrderDO orderDO = buildOrder(goodsDetailVO, requestDTO);
        int orderInsertRows = seckillOrderMapper.insert(orderDO);
        if (orderInsertRows != 1 || orderDO.getId() == null) {
            throw new BizException(ResultCode.ORDER_CREATE_FAILED, HttpStatus.INTERNAL_SERVER_ERROR);
        }

        // 生成库存流水日志
        StockLogDO stockLogDO = buildStockLog(goodsDetailVO.getSeckillGoodsId(), requestDTO.getPurchaseQuantity(), currentAvailableStock, orderDO);
        int stockLogInsertRows = stockLogMapper.insert(stockLogDO);
        if (stockLogInsertRows != 1) {
            throw new BizException(ResultCode.STOCK_LOG_CREATE_FAILED, HttpStatus.INTERNAL_SERVER_ERROR);
        }

        // 更新用户抢购记录状态
        int updateRecordRows = userSeckillRecordMapper.updateToSuccess(userSeckillRecord.getId(), orderDO.getId());
        if (updateRecordRows != 1) {
            throw new BizException(ResultCode.USER_RECORD_UPDATE_FAILED, HttpStatus.INTERNAL_SERVER_ERROR);
        }

        return buildPurchaseResponse(orderDO);
    }


    private SeckillOrderDO buildOrder(SeckillGoodsDetailVO goodsDetailVO, SeckillPurchaseRequestDTO requestDTO) {
        SeckillOrderDO orderDO = new SeckillOrderDO();
        orderDO.setOrderNo(generateOrderNo());
        orderDO.setUserId(requestDTO.getUserId());
        orderDO.setActivityId(goodsDetailVO.getActivityId());
        orderDO.setSeckillGoodsId(goodsDetailVO.getSeckillGoodsId());
        orderDO.setProductId(goodsDetailVO.getProductId());
        orderDO.setPurchaseQuantity(requestDTO.getPurchaseQuantity());
        orderDO.setUnitPrice(goodsDetailVO.getSeckillPrice());
        orderDO.setTotalAmount(goodsDetailVO.getSeckillPrice().multiply(BigDecimal.valueOf(requestDTO.getPurchaseQuantity())));
        orderDO.setOrderStatus(1);
        orderDO.setRemark("seckill purchase");
        return orderDO;
    }

    private UserSeckillRecordDO buildPendingRecord(SeckillGoodsDetailVO goodsDetailVO, SeckillPurchaseRequestDTO requestDTO) {
        UserSeckillRecordDO userSeckillRecordDO = new UserSeckillRecordDO();
        userSeckillRecordDO.setUserId(requestDTO.getUserId());
        userSeckillRecordDO.setActivityId(goodsDetailVO.getActivityId());
        userSeckillRecordDO.setSeckillGoodsId(goodsDetailVO.getSeckillGoodsId());
        userSeckillRecordDO.setClientRequestId(requestDTO.getClientRequestId());
        userSeckillRecordDO.setRecordStatus(1);
        return userSeckillRecordDO;
    }

    private StockLogDO buildStockLog(Long seckillGoodsId, Integer purchaseQuantity, Integer currentAvailableStock, SeckillOrderDO orderDO) {
        StockLogDO stockLogDO = new StockLogDO();
        int afterStock = currentAvailableStock;
        int beforeStock = afterStock + purchaseQuantity;

        stockLogDO.setSeckillGoodsId(seckillGoodsId);
        stockLogDO.setOrderNo(orderDO.getOrderNo());
        stockLogDO.setChangeType(2);
        stockLogDO.setChangeCount(purchaseQuantity);
        stockLogDO.setBeforeStock(beforeStock);
        stockLogDO.setAfterStock(afterStock);
        stockLogDO.setBizNo(orderDO.getOrderNo());
        stockLogDO.setRemark("seckill deduct stock");
        return stockLogDO;
    }

    private String generateOrderNo() {
        return "SK" + LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
                + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();

    }

    private SeckillPurchaseResponseVO handleDuplicatePurchase(SeckillGoodsDetailVO goodsDetailVO, SeckillPurchaseRequestDTO requestDTO) {
        UserSeckillRecordDO existingRecord = userSeckillRecordMapper.selectByUserAndGoods(
                requestDTO.getUserId(),
                goodsDetailVO.getSeckillGoodsId());

        if (existingRecord == null || existingRecord.getId() == null) {
            throw new BizException(ResultCode.USER_RECORD_CREATE_FAILED, HttpStatus.INTERNAL_SERVER_ERROR);
        }

        if (!requestDTO.getClientRequestId().equals(existingRecord.getClientRequestId())) {
            throw new BizException(ResultCode.REPEAT_PURCHASE, HttpStatus.OK);
        }

        if (Integer.valueOf(1).equals(existingRecord.getRecordStatus())) {
            throw new BizException(ResultCode.REQUEST_DUPLICATED, HttpStatus.OK);
        }

        if (!Integer.valueOf(2).equals(existingRecord.getRecordStatus()) || existingRecord.getOrderId() == null) {
            throw new BizException(ResultCode.USER_RECORD_STATUS_INVALID, HttpStatus.INTERNAL_SERVER_ERROR);
        }

        SeckillOrderDO existingOrder = seckillOrderMapper.selectById(existingRecord.getOrderId());
        if (existingOrder == null || existingOrder.getId() == null) {
            throw new BizException(ResultCode.USER_RECORD_STATUS_INVALID, HttpStatus.INTERNAL_SERVER_ERROR);
        }

        return buildPurchaseResponse(existingOrder);
    }

    private SeckillPurchaseResponseVO buildPurchaseResponse(SeckillOrderDO orderDO) {
        SeckillPurchaseResponseVO responseVO = new SeckillPurchaseResponseVO();
        responseVO.setOrderId(orderDO.getId());
        responseVO.setOrderNo(orderDO.getOrderNo());
        responseVO.setOrderStatus(orderDO.getOrderStatus());
        return responseVO;
    }

    private PurchaseAvailability calculatePurchaseAvailability(SeckillGoodsDetailVO detailVO) {
        LocalDateTime now = LocalDateTime.now();

        if (detailVO.getGoodsStatus() == null || detailVO.getGoodsStatus() != 2) {
            return new PurchaseAvailability(false, ResultCode.GOODS_UNAVAILABLE);
        }

        if (detailVO.getActivityStatus() == null || detailVO.getActivityStatus() != 2) {
            return new PurchaseAvailability(false, ResultCode.ACTIVITY_UNAVAILABLE);
        }

        if (detailVO.getProductStatus() == null || detailVO.getProductStatus() != 1) {
            return new PurchaseAvailability(false, ResultCode.PRODUCT_OFFLINE);
        }

        if (detailVO.getStartTime() == null || detailVO.getEndTime() == null) {
            return new PurchaseAvailability(false, ResultCode.TIME_CONFIG_INVALID);
        }

        if (now.isBefore(detailVO.getStartTime())) {
            return new PurchaseAvailability(false, ResultCode.ACTIVITY_NOT_STARTED);
        }

        if (now.isAfter(detailVO.getEndTime())) {
            return new PurchaseAvailability(false, ResultCode.ACTIVITY_ENDED);
        }

        if (detailVO.getAvailableStock() == null || detailVO.getAvailableStock() <= 0) {
            return new PurchaseAvailability(false, ResultCode.STOCK_NOT_ENOUGH);
        }

        return new PurchaseAvailability(true, null);
    }

    private HttpStatus resolveHttpStatus(ResultCode resultCode) {
        return switch (resultCode) {
            case INVALID_PARAM, PARAM_MISSING, PARAM_TYPE_MISMATCH, UNSUPPORTED_PURCHASE_QUANTITY, REQUEST_ID_MISSING ->
                    HttpStatus.BAD_REQUEST;
            case GOODS_NOT_FOUND, ACTIVITY_NOT_FOUND, PRODUCT_NOT_FOUND ->
                    HttpStatus.NOT_FOUND;
            case STOCK_NOT_ENOUGH, PRODUCT_OFFLINE, ACTIVITY_NOT_STARTED, ACTIVITY_ENDED,
                 GOODS_UNAVAILABLE, ACTIVITY_UNAVAILABLE, REPEAT_PURCHASE,
                 EXCEED_LIMIT_PER_USER, REQUEST_DUPLICATED ->
                    HttpStatus.OK;
            case SUCCESS, USER_RECORD_STATUS_INVALID, ORDER_CREATE_FAILED, ORDER_NOT_FOUND,
                 ORDER_STATUS_INVALID, DEDUCT_STOCK_FAILED, USER_RECORD_CREATE_FAILED,
                 USER_RECORD_UPDATE_FAILED, STOCK_LOG_CREATE_FAILED, CONFIGURATION_ERROR,
                 DATABASE_ERROR, INTERNAL_ERROR ->
                    HttpStatus.INTERNAL_SERVER_ERROR;
            default -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }

    private record PurchaseAvailability(boolean canPurchase, ResultCode errorCode) {
    }
}
