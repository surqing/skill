package top.surqing.seckill;

import org.springframework.boot.SpringApplication;

public class TestSeckillApplication {

    public static void main(String[] args) {
        SpringApplication.from(SeckillApplication::main).with(TestcontainersConfiguration.class).run(args);
    }

}
