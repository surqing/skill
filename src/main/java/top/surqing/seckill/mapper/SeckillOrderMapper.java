package top.surqing.seckill.mapper;

import org.apache.ibatis.annotations.Param;
import top.surqing.seckill.domain.SeckillOrderDO;

public interface SeckillOrderMapper {

	int insert(SeckillOrderDO orderDO);

	SeckillOrderDO selectById(@Param("id") Long id);
}
