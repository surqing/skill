package top.surqing.seckill.service.impl;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import top.surqing.seckill.common.BizException;
import top.surqing.seckill.common.ResultCode;
import top.surqing.seckill.domain.SeckillOrderDO;
import top.surqing.seckill.domain.StockLogDO;
import top.surqing.seckill.domain.UserSeckillRecordDO;
import top.surqing.seckill.dto.SeckillPurchaseRequestDTO;
import top.surqing.seckill.mapper.SeckillGoodsMapper;
import top.surqing.seckill.mapper.SeckillOrderMapper;
import top.surqing.seckill.mapper.StockLogMapper;
import top.surqing.seckill.mapper.UserSeckillRecordMapper;
import top.surqing.seckill.vo.SeckillGoodsDetailVO;
import top.surqing.seckill.vo.SeckillPurchaseResponseVO;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SeckillGoodsServiceImplTest {

    @Mock
    private SeckillGoodsMapper seckillGoodsMapper;

    @Mock
    private UserSeckillRecordMapper userSeckillRecordMapper;

    @Mock
    private SeckillOrderMapper seckillOrderMapper;

    @Mock
    private StockLogMapper stockLogMapper;

    @InjectMocks
    private SeckillGoodsServiceImpl seckillGoodsService;

    @Test
    void purchase_shouldWriteStockLogWithActualBeforeAfterStock() {
        SeckillGoodsDetailVO goodsDetailVO = buildAvailableGoodsDetail();
        SeckillPurchaseRequestDTO requestDTO = buildRequest("req-001");

        when(seckillGoodsMapper.selectDetailById(3001L)).thenReturn(goodsDetailVO);
        doAnswer(invocation -> {
            UserSeckillRecordDO recordDO = invocation.getArgument(0);
            recordDO.setId(10L);
            return 1;
        }).when(userSeckillRecordMapper).insertPendingRecord(any(UserSeckillRecordDO.class));
        when(seckillGoodsMapper.deductStock(3001L, 1)).thenReturn(1);
        when(seckillGoodsMapper.selectAvailableStockById(3001L)).thenReturn(99);
        doAnswer(invocation -> {
            SeckillOrderDO orderDO = invocation.getArgument(0);
            orderDO.setId(20L);
            return 1;
        }).when(seckillOrderMapper).insert(any(SeckillOrderDO.class));
        when(stockLogMapper.insert(any(StockLogDO.class))).thenReturn(1);
        when(userSeckillRecordMapper.updateToSuccess(10L, 20L)).thenReturn(1);

        SeckillPurchaseResponseVO responseVO = seckillGoodsService.purchase(3001L, requestDTO);

        ArgumentCaptor<UserSeckillRecordDO> recordCaptor = ArgumentCaptor.forClass(UserSeckillRecordDO.class);
        verify(userSeckillRecordMapper).insertPendingRecord(recordCaptor.capture());
        assertThat(recordCaptor.getValue().getClientRequestId()).isEqualTo("req-001");

        ArgumentCaptor<StockLogDO> stockLogCaptor = ArgumentCaptor.forClass(StockLogDO.class);
        verify(stockLogMapper).insert(stockLogCaptor.capture());
        assertThat(stockLogCaptor.getValue().getBeforeStock()).isEqualTo(100);
        assertThat(stockLogCaptor.getValue().getAfterStock()).isEqualTo(99);

        assertThat(responseVO.getOrderId()).isEqualTo(20L);
        assertThat(responseVO.getOrderStatus()).isEqualTo(1);
        assertThat(responseVO.getOrderNo()).startsWith("SK");
    }

    @Test
    void purchase_shouldReturnExistingOrderForSameClientRequestIdRetry() {
        SeckillGoodsDetailVO goodsDetailVO = buildAvailableGoodsDetail();
        SeckillPurchaseRequestDTO requestDTO = buildRequest("req-001");
        UserSeckillRecordDO existingRecord = new UserSeckillRecordDO();
        existingRecord.setId(10L);
        existingRecord.setUserId(9001L);
        existingRecord.setSeckillGoodsId(3001L);
        existingRecord.setClientRequestId("req-001");
        existingRecord.setRecordStatus(2);
        existingRecord.setOrderId(20L);

        SeckillOrderDO existingOrder = new SeckillOrderDO();
        existingOrder.setId(20L);
        existingOrder.setOrderNo("SK202604150001");
        existingOrder.setOrderStatus(1);

        when(seckillGoodsMapper.selectDetailById(3001L)).thenReturn(goodsDetailVO);
        when(userSeckillRecordMapper.insertPendingRecord(any(UserSeckillRecordDO.class)))
                .thenThrow(new DuplicateKeyException("duplicate"));
        when(userSeckillRecordMapper.selectByUserAndGoods(9001L, 3001L)).thenReturn(existingRecord);
        when(seckillOrderMapper.selectById(20L)).thenReturn(existingOrder);

        SeckillPurchaseResponseVO responseVO = seckillGoodsService.purchase(3001L, requestDTO);

        assertThat(responseVO.getOrderId()).isEqualTo(20L);
        assertThat(responseVO.getOrderNo()).isEqualTo("SK202604150001");
        assertThat(responseVO.getOrderStatus()).isEqualTo(1);

        verify(seckillGoodsMapper, never()).deductStock(any(Long.class), any(Integer.class));
        verify(seckillOrderMapper, never()).insert(any(SeckillOrderDO.class));
        verify(stockLogMapper, never()).insert(any(StockLogDO.class));
    }

    @Test
    void purchase_shouldRejectRepeatPurchaseWhenClientRequestIdDiffers() {
        SeckillGoodsDetailVO goodsDetailVO = buildAvailableGoodsDetail();
        SeckillPurchaseRequestDTO requestDTO = buildRequest("req-new");
        UserSeckillRecordDO existingRecord = new UserSeckillRecordDO();
        existingRecord.setId(10L);
        existingRecord.setUserId(9001L);
        existingRecord.setSeckillGoodsId(3001L);
        existingRecord.setClientRequestId("req-old");
        existingRecord.setRecordStatus(2);
        existingRecord.setOrderId(20L);

        when(seckillGoodsMapper.selectDetailById(3001L)).thenReturn(goodsDetailVO);
        when(userSeckillRecordMapper.insertPendingRecord(any(UserSeckillRecordDO.class)))
                .thenThrow(new DuplicateKeyException("duplicate"));
        when(userSeckillRecordMapper.selectByUserAndGoods(9001L, 3001L)).thenReturn(existingRecord);

        assertThatThrownBy(() -> seckillGoodsService.purchase(3001L, requestDTO))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> {
                    BizException bizException = (BizException) ex;
                    assertThat(bizException.getCode()).isEqualTo(ResultCode.REPEAT_PURCHASE.getCode());
                    assertThat(bizException.getHttpStatus()).isEqualTo(HttpStatus.OK);
                });
    }

    @Test
    void purchase_shouldUseActivityUnavailableWhenActivityStatusIsInvalid() {
        SeckillGoodsDetailVO goodsDetailVO = buildAvailableGoodsDetail();
        goodsDetailVO.setActivityStatus(1);

        when(seckillGoodsMapper.selectDetailById(3001L)).thenReturn(goodsDetailVO);

        assertThatThrownBy(() -> seckillGoodsService.purchase(3001L, buildRequest("req-001")))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> {
                    BizException bizException = (BizException) ex;
                    assertThat(bizException.getCode()).isEqualTo(ResultCode.ACTIVITY_UNAVAILABLE.getCode());
                    assertThat(bizException.getHttpStatus()).isEqualTo(HttpStatus.OK);
                });
    }

    @Test
    void purchase_shouldRejectBlankClientRequestId() {
        SeckillPurchaseRequestDTO requestDTO = buildRequest("   ");

        when(seckillGoodsMapper.selectDetailById(3001L)).thenReturn(buildAvailableGoodsDetail());

        assertThatThrownBy(() -> seckillGoodsService.purchase(3001L, requestDTO))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> {
                    BizException bizException = (BizException) ex;
                    assertThat(bizException.getCode()).isEqualTo(ResultCode.REQUEST_ID_MISSING.getCode());
                    assertThat(bizException.getHttpStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                });
    }

    private SeckillPurchaseRequestDTO buildRequest(String clientRequestId) {
        SeckillPurchaseRequestDTO requestDTO = new SeckillPurchaseRequestDTO();
        requestDTO.setUserId(9001L);
        requestDTO.setPurchaseQuantity(1);
        requestDTO.setClientRequestId(clientRequestId);
        return requestDTO;
    }

    private SeckillGoodsDetailVO buildAvailableGoodsDetail() {
        SeckillGoodsDetailVO detailVO = new SeckillGoodsDetailVO();
        detailVO.setSeckillGoodsId(3001L);
        detailVO.setActivityId(2001L);
        detailVO.setProductId(1001L);
        detailVO.setSeckillPrice(new BigDecimal("4999.00"));
        detailVO.setAvailableStock(100);
        detailVO.setLimitPerUser(1);
        detailVO.setGoodsStatus(2);
        detailVO.setActivityStatus(2);
        detailVO.setProductStatus(1);
        detailVO.setStartTime(LocalDateTime.now().minusMinutes(10));
        detailVO.setEndTime(LocalDateTime.now().plusMinutes(10));
        return detailVO;
    }
}
