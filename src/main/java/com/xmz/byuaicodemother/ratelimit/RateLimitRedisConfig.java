package com.xmz.byuaicodemother.ratelimit;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.boot.data.redis.autoconfigure.DataRedisConnectionDetails;
import org.springframework.boot.data.redis.autoconfigure.DataRedisProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;
import org.springframework.web.util.UriComponentsBuilder;

@Configuration(proxyBeanMethods = false)
public class RateLimitRedisConfig {

    @Bean(destroyMethod = "shutdown")
    RedissonClient rateLimitRedissonClient(DataRedisConnectionDetails connection, DataRedisProperties properties) {
        var endpoint = connection.getStandalone();
        boolean ssl = properties.getSsl().isEnabled() || connection.getSslBundle() != null;
        String address = UriComponentsBuilder.newInstance().scheme(ssl ? "rediss" : "redis")
                .host(endpoint.getHost()).port(endpoint.getPort()).build().toUriString();

        // Redisson 独立负责限流，登录会话和缓存继续使用原有 Redis 客户端。
        Config config = new Config();
        config.setLazyInitialization(true);
        var server = config.useSingleServer().setAddress(address).setDatabase(endpoint.getDatabase())
                .setConnectionMinimumIdleSize(1).setRetryAttempts(0);
        if (StringUtils.hasText(connection.getUsername())) server.setUsername(connection.getUsername());
        if (StringUtils.hasText(connection.getPassword())) server.setPassword(connection.getPassword());
        if (properties.getConnectTimeout() != null) server.setConnectTimeout(Math.toIntExact(properties.getConnectTimeout().toMillis()));
        if (properties.getTimeout() != null) server.setTimeout(Math.toIntExact(properties.getTimeout().toMillis()));
        return Redisson.create(config);
    }
}
