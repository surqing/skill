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
import top.surqing.seckill.mapper.StockLogMapper;
import top.surqing.seckill.mapper.UserSeckillRecordMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RedisSeckillPurchaseServiceTest {

    private static final String VALID_IDS_KEY = "seckill:v2:goods:valid-ids";
    private static final String VALID_IDS_LOADED_KEY = "seckill:v2:goods:valid-ids:loaded";

    @Mock
    private SeckillGoodsMapper seckillGoodsMapper;

    @Mock
    private UserSeckillRecordMapper userSeckillRecordMapper;

    @Mock
    private SeckillOrderMapper seckillOrderMapper;

    @Mock
    private StockLogMapper stockLogMapper;

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Mock
    private SetOperations<String, String> setOperations;

    private RedisSeckillPurchaseService redisSeckillPurchaseService;

    @BeforeEach
    void setUp() {
        redisSeckillPurchaseService = new RedisSeckillPurchaseService(
                seckillGoodsMapper,
                userSeckillRecordMapper,
                seckillOrderMapper,
                stockLogMapper,
                stringRedisTemplate);
    }

    @Test
    void purchase_shouldRejectInvalidGoodsIdWithoutDbFallbackOrEmptyCache() {
        when(stringRedisTemplate.hasKey(VALID_IDS_LOADED_KEY)).thenReturn(true);
        when(stringRedisTemplate.hasKey(VALID_IDS_KEY)).thenReturn(true);
        when(stringRedisTemplate.opsForSet()).thenReturn(setOperations);
        when(setOperations.isMember(VALID_IDS_KEY, "999999")).thenReturn(false);

        assertThatThrownBy(() -> redisSeckillPurchaseService.purchase(999999L, buildRequest()))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getCode())
                        .isEqualTo(ResultCode.GOODS_NOT_FOUND.getCode()));

        verify(seckillGoodsMapper, never()).selectExistingSeckillGoodsIds();
        verify(seckillGoodsMapper, never()).selectDetailById(999999L);
        verify(stringRedisTemplate, never()).opsForHash();
    }

    private SeckillPurchaseRequestDTO buildRequest() {
        SeckillPurchaseRequestDTO requestDTO = new SeckillPurchaseRequestDTO();
        requestDTO.setUserId(9001L);
        requestDTO.setPurchaseQuantity(1);
        requestDTO.setClientRequestId("req-001");
        return requestDTO;
    }
}
