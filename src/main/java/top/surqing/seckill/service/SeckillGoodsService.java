package top.surqing.seckill.service;

import top.surqing.seckill.domain.SeckillGoodsDO;
import top.surqing.seckill.dto.SeckillPurchaseRequestDTO;
import top.surqing.seckill.vo.SeckillGoodsDetailVO;
import top.surqing.seckill.vo.SeckillPurchaseResponseVO;

public interface SeckillGoodsService {

    SeckillGoodsDO getById(Long id);

    SeckillGoodsDetailVO getDetailById(Long id);

    SeckillPurchaseResponseVO purchase(Long id, SeckillPurchaseRequestDTO requestDTO);
}
