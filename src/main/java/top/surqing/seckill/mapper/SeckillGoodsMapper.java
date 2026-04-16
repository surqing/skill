package top.surqing.seckill.mapper;

import org.apache.ibatis.annotations.Param;
import top.surqing.seckill.domain.SeckillGoodsDO;
import top.surqing.seckill.vo.SeckillGoodsDetailVO;

import java.util.List;

public interface SeckillGoodsMapper {

    SeckillGoodsDO selectById(@Param("id") Long id);

    SeckillGoodsDetailVO selectDetailById(@Param("id") Long id);

    List<Long> selectExistingSeckillGoodsIds();

    int deductStock(@Param("id") Long id, @Param("purchaseQuantity") Integer purchaseQuantity);

    Integer selectAvailableStockById(@Param("id") Long id);
}
