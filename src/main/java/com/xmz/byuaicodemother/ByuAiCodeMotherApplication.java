package com.xmz.byuaicodemother;


import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;


@SpringBootApplication()
@MapperScan("com.xmz.byuaicodemother.mapper")
public class ByuAiCodeMotherApplication {

    public static void main(String[] args) {
        SpringApplication.run(ByuAiCodeMotherApplication.class, args);
    }

}
