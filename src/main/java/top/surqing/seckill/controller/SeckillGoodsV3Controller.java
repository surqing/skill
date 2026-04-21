package top.surqing.seckill.controller;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import top.surqing.seckill.common.ApiResponse;
import top.surqing.seckill.domain.SeckillGoodsDO;
import top.surqing.seckill.dto.SeckillPurchaseRequestDTO;
import top.surqing.seckill.service.SeckillGoodsService;
import top.surqing.seckill.service.impl.RedisMqSeckillPurchaseService;
import top.surqing.seckill.vo.SeckillGoodsDetailVO;
import top.surqing.seckill.vo.SeckillPurchaseResultVO;

@RestController
@RequestMapping("/api/v3/seckill/goods")
public class SeckillGoodsV3Controller {

    private final SeckillGoodsService seckillGoodsService;
    private final RedisMqSeckillPurchaseService redisMqSeckillPurchaseService;

    public SeckillGoodsV3Controller(SeckillGoodsService seckillGoodsService,
                                    RedisMqSeckillPurchaseService redisMqSeckillPurchaseService) {
        this.seckillGoodsService = seckillGoodsService;
        this.redisMqSeckillPurchaseService = redisMqSeckillPurchaseService;
    }

    @GetMapping("/{id}")
    public ApiResponse<SeckillGoodsDO> getById(@PathVariable Long id) {
        return ApiResponse.success(seckillGoodsService.getById(id));
    }

    @GetMapping("/{id}/detail")
    public ApiResponse<SeckillGoodsDetailVO> getDetailById(@PathVariable Long id) {
        return ApiResponse.success(redisMqSeckillPurchaseService.getDetailById(id));
    }

    @PostMapping("/{id}/warmup")
    public ApiResponse<SeckillGoodsDetailVO> warmUp(@PathVariable Long id) {
        return ApiResponse.success(redisMqSeckillPurchaseService.warmUp(id));
    }

    @PostMapping("/{id}/purchase")
    public ApiResponse<SeckillPurchaseResultVO> purchase(
            @PathVariable("id") Long seckillGoodsId,
            @RequestBody @Valid SeckillPurchaseRequestDTO requestDTO) {
        return ApiResponse.success(redisMqSeckillPurchaseService.purchase(seckillGoodsId, requestDTO));
    }

    @GetMapping("/{id}/purchase/result")
    public ApiResponse<SeckillPurchaseResultVO> getPurchaseResult(@PathVariable("id") Long seckillGoodsId,
                                                                  @RequestParam Long userId,
                                                                  @RequestParam String clientRequestId) {
        return ApiResponse.success(redisMqSeckillPurchaseService.getPurchaseResult(seckillGoodsId, userId, clientRequestId));
    }
}
