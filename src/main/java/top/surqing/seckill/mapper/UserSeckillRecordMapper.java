package top.surqing.seckill.mapper;

import org.apache.ibatis.annotations.Param;
import top.surqing.seckill.domain.UserSeckillRecordDO;

public interface UserSeckillRecordMapper {

	UserSeckillRecordDO selectByUserAndGoods(@Param("userId") Long userId,
											 @Param("seckillGoodsId") Long seckillGoodsId);

	int insertPendingRecord(UserSeckillRecordDO userSeckillRecordDO);

	int updateToSuccess(@Param("recordId") Long recordId,
						@Param("orderId") Long orderId);

	int updateStatus(@Param("recordId") Long recordId,
					 @Param("recordStatus") Integer recordStatus);

}
