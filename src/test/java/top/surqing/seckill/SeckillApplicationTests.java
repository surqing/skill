package top.surqing.seckill;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import top.surqing.seckill.mapper.SeckillGoodsMapper;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThatCode;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@ActiveProfiles("reset")
class SeckillApplicationTests {

    @Autowired
    private SeckillGoodsMapper seckillGoodsMapper;

    @Test
    void contextLoads() {
    }

    @Test
    void shouldRegisterWarmupMapperStatement() {
        LocalDateTime now = LocalDateTime.now();
        assertThatCode(() -> seckillGoodsMapper.selectWarmupCandidateIds(now, now.plusMinutes(10)))
                .doesNotThrowAnyException();
    }

}
