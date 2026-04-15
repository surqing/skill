package top.surqing.seckill.controller;


import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import top.surqing.seckill.common.ApiResponse;
import top.surqing.seckill.domain.SeckillGoodsDO;
import top.surqing.seckill.dto.SeckillPurchaseRequestDTO;
import top.surqing.seckill.service.SeckillGoodsService;
import top.surqing.seckill.vo.SeckillGoodsDetailVO;
import top.surqing.seckill.vo.SeckillPurchaseResponseVO;

@RestController
@RequestMapping("/api/v1/seckill/goods")
public class SeckillGoodsController {

    private final SeckillGoodsService seckillGoodsService;

    public SeckillGoodsController(SeckillGoodsService seckillGoodsService) {
        this.seckillGoodsService = seckillGoodsService;
    }


    @GetMapping("/{id}")
    public ApiResponse<SeckillGoodsDO> getById(@PathVariable Long id) {
        return ApiResponse.success(seckillGoodsService.getById(id));
    }


    @GetMapping("/{id}/detail")
    public ApiResponse<SeckillGoodsDetailVO> getDetailById(@PathVariable Long id) {
        return ApiResponse.success(seckillGoodsService.getDetailById(id));
    }


    @PostMapping("/{id}/purchase")
    public ApiResponse<SeckillPurchaseResponseVO> purchase(
            @PathVariable("id") Long seckillGoodsId,
            @RequestBody @Valid SeckillPurchaseRequestDTO requestDTO) {
        return ApiResponse.success(seckillGoodsService.purchase(seckillGoodsId, requestDTO));
    }
}
