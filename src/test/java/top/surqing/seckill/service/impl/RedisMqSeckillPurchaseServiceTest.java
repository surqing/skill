package top.surqing.seckill.service.impl;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import top.surqing.seckill.common.BizException;
import top.surqing.seckill.common.ResultCode;
import top.surqing.seckill.dto.SeckillPurchaseRequestDTO;
import top.surqing.seckill.mapper.SeckillGoodsMapper;
import top.surqing.seckill.mapper.SeckillOrderMapper;
import top.surqing.seckill.mapper.UserSeckillRecordMapper;
import top.surqing.seckill.mq.V3RabbitPublisher;
import top.surqing.seckill.support.RedisAutoRenewLockSupport;
import top.surqing.seckill.vo.SeckillGoodsDetailVO;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RedisMqSeckillPurchaseServiceTest {

    private static final String VALID_IDS_KEY = "seckill:v3:goods:valid-ids";
    private static final String VALID_IDS_LOADED_KEY = "seckill:v3:goods:valid-ids:loaded";

    @Mock
    private SeckillGoodsMapper seckillGoodsMapper;

    @Mock
    private UserSeckillRecordMapper userSeckillRecordMapper;

    @Mock
    private SeckillOrderMapper seckillOrderMapper;

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Mock
    private V3RabbitPublisher v3RabbitPublisher;

    @Mock
    private RedisAutoRenewLockSupport redisAutoRenewLockSupport;

    @Mock
    private SetOperations<String, String> setOperations;

    private RedisMqSeckillPurchaseService redisMqSeckillPurchaseService;

    @BeforeEach
    void setUp() {
        redisMqSeckillPurchaseService = new RedisMqSeckillPurchaseService(
                seckillGoodsMapper,
                userSeckillRecordMapper,
                seckillOrderMapper,
                stringRedisTemplate,
                v3RabbitPublisher,
                redisAutoRenewLockSupport);
    }

    @Test
    void purchase_shouldRejectInvalidGoodsIdWithoutDbFallbackOrEmptyCache() {
        when(stringRedisTemplate.hasKey(VALID_IDS_LOADED_KEY)).thenReturn(true);
        when(stringRedisTemplate.hasKey(VALID_IDS_KEY)).thenReturn(true);
        when(stringRedisTemplate.opsForSet()).thenReturn(setOperations);
        when(setOperations.isMember(VALID_IDS_KEY, "999999")).thenReturn(false);

        assertThatThrownBy(() -> redisMqSeckillPurchaseService.purchase(999999L, buildRequest()))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getCode())
                        .isEqualTo(ResultCode.GOODS_NOT_FOUND.getCode()));

        verify(seckillGoodsMapper, never()).selectExistingSeckillGoodsIds();
        verify(seckillGoodsMapper, never()).selectDetailById(999999L);
        verify(stringRedisTemplate, never()).opsForHash();
    }

    @Test
    void getDetailById_shouldUseTimeWindowInsteadOfGoodsStatus() {
        SeckillGoodsDetailVO detailVO = buildDetailVO();
        detailVO.setGoodsStatus(1);
        detailVO.setStartTime(LocalDateTime.now().plusMinutes(5));
        detailVO.setEndTime(LocalDateTime.now().plusMinutes(15));
        when(seckillGoodsMapper.selectDetailById(3001L)).thenReturn(detailVO);

        SeckillGoodsDetailVO response = redisMqSeckillPurchaseService.getDetailById(3001L);

        assertThat(response.getCanPurchase()).isFalse();
        assertThat(response.getPurchaseDisabledReason()).isEqualTo(ResultCode.ACTIVITY_NOT_STARTED.getMessage());
    }

    @Test
    void getDetailById_shouldRejectDisabledActivitySwitch() {
        SeckillGoodsDetailVO detailVO = buildDetailVO();
        detailVO.setActivityStatus(4);
        when(seckillGoodsMapper.selectDetailById(3001L)).thenReturn(detailVO);

        SeckillGoodsDetailVO response = redisMqSeckillPurchaseService.getDetailById(3001L);

        assertThat(response.getCanPurchase()).isFalse();
        assertThat(response.getPurchaseDisabledReason()).isEqualTo(ResultCode.ACTIVITY_UNAVAILABLE.getMessage());
    }

    private SeckillPurchaseRequestDTO buildRequest() {
        SeckillPurchaseRequestDTO requestDTO = new SeckillPurchaseRequestDTO();
        requestDTO.setUserId(9001L);
        requestDTO.setPurchaseQuantity(1);
        requestDTO.setClientRequestId("req-001");
        return requestDTO;
    }

    private SeckillGoodsDetailVO buildDetailVO() {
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
