package com.xmz.byuaicodemother.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;

import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.ToStringSerializer;

/**
 * Spring MVC JSON 配置
 */
@Configuration
public class JsonConfig {

    /**
     * 添加 Long 转 JSON 字符串的配置
     */
    @Bean
    public JsonMapperBuilderCustomizer jsonMapperBuilderCustomizer() {

        return builder -> {
            // 创建 Jackson 模块
            SimpleModule module = new SimpleModule();

            // Long 包装类型转字符串
            module.addSerializer(
                    Long.class,
                    ToStringSerializer.instance
            );

            // long 基本类型转字符串
            module.addSerializer(
                    Long.TYPE,
                    ToStringSerializer.instance
            );

            // 注册模块
            builder.addModule(module);
        };
    }
}