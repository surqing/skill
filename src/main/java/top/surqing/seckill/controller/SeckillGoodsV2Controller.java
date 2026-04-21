package top.surqing.seckill.controller;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import top.surqing.seckill.common.ApiResponse;
import top.surqing.seckill.domain.SeckillGoodsDO;
import top.surqing.seckill.dto.SeckillPurchaseRequestDTO;
import top.surqing.seckill.service.SeckillGoodsService;
import top.surqing.seckill.service.impl.RedisSeckillPurchaseService;
import top.surqing.seckill.vo.SeckillGoodsDetailVO;
import top.surqing.seckill.vo.SeckillPurchaseResponseVO;

@RestController
@RequestMapping("/api/v2/seckill/goods")
public class SeckillGoodsV2Controller {

    private final SeckillGoodsService seckillGoodsService;
    private final RedisSeckillPurchaseService redisSeckillPurchaseService;

    public SeckillGoodsV2Controller(SeckillGoodsService seckillGoodsService,
                                    RedisSeckillPurchaseService redisSeckillPurchaseService) {
        this.seckillGoodsService = seckillGoodsService;
        this.redisSeckillPurchaseService = redisSeckillPurchaseService;
    }

    @GetMapping("/{id}")
    public ApiResponse<SeckillGoodsDO> getById(@PathVariable Long id) {
        return ApiResponse.success(seckillGoodsService.getById(id));
    }

    @GetMapping("/{id}/detail")
    public ApiResponse<SeckillGoodsDetailVO> getDetailById(@PathVariable Long id) {
        return ApiResponse.success(redisSeckillPurchaseService.getDetailById(id));
    }

    @PostMapping("/{id}/warmup")
    public ApiResponse<SeckillGoodsDetailVO> warmUp(@PathVariable Long id) {
        return ApiResponse.success(redisSeckillPurchaseService.warmUp(id));
    }

    @PostMapping("/{id}/purchase")
    public ApiResponse<SeckillPurchaseResponseVO> purchase(
            @PathVariable("id") Long seckillGoodsId,
            @RequestBody @Valid SeckillPurchaseRequestDTO requestDTO) {
        return ApiResponse.success(redisSeckillPurchaseService.purchase(seckillGoodsId, requestDTO));
    }
}
