package com.xmz.byuaicodemother.ratelimit;

import com.xmz.byuaicodemother.exception.BusinessException;
import com.xmz.byuaicodemother.exception.ErrorCode;
import com.xmz.byuaicodemother.model.entity.User;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.redisson.api.RedissonClient;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.boot.data.redis.autoconfigure.DataRedisConnectionDetails;
import org.springframework.boot.data.redis.autoconfigure.DataRedisProperties;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.ArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@EnabledIfSystemProperty(named = "byu.redis.integration", matches = "true")
class RedisRateLimitIntegrationTest {

    @Resource
    private RedissonClient redisson;
    @Resource
    private DataRedisConnectionDetails connection;
    @Resource
    private DataRedisProperties properties;

    @Test
    void sharesFivePermitsAcrossClientsAndKeepsUsersIndependent() throws Exception {
        User alice = User.builder().id(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE - 1)).build();
        User bob = User.builder().id(alice.getId() + 1).build();
        RedissonClient second = new RateLimitRedisConfig().rateLimitRedissonClient(connection, properties);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var firstEndpoint = endpoint(redisson);
            var secondEndpoint = endpoint(second);
            var requests = new ArrayList<Future<Boolean>>();
            for (int i = 0; i < 10; i++) {
                var endpoint = i % 2 == 0 ? firstEndpoint : secondEndpoint;
                requests.add(workers.submit(() -> {
                    try {
                        endpoint.request(alice);
                        return true;
                    } catch (BusinessException error) {
                        assertEquals(ErrorCode.TOO_MANY_REQUEST.getCode(), error.getCode());
                        return false;
                    }
                }));
            }
            int allowed = 0;
            for (var request : requests) {
                if (request.get(10, TimeUnit.SECONDS)) allowed++;
            }
            assertEquals(5, allowed);
            assertDoesNotThrow(() -> secondEndpoint.request(bob));
            assertTrue(redisson.getRateLimiter(key(alice)).remainTimeToLive() > 0);
        } finally {
            redisson.getRateLimiter(key(alice)).delete();
            redisson.getRateLimiter(key(bob)).delete();
            second.shutdown();
        }
    }

    private static String key(User user) {
        return RateLimitAspect.PREFIX + "integration:5:60:user:" + user.getId();
    }

    private static Endpoint endpoint(RedissonClient client) {
        var proxy = new AspectJProxyFactory(new Endpoint());
        proxy.addAspect(new RateLimitAspect(client));
        return proxy.getProxy();
    }

    static class Endpoint {
        @RateLimit(key = "integration", permits = 5, intervalSeconds = 60)
        public void request(User user) {
        }
    }
}
