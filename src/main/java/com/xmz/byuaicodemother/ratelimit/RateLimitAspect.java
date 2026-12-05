package com.xmz.byuaicodemother.ratelimit;

import com.xmz.byuaicodemother.exception.BusinessException;
import com.xmz.byuaicodemother.exception.ErrorCode;
import com.xmz.byuaicodemother.model.entity.User;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Before;
import org.redisson.api.RateType;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Arrays;

@Aspect
@Component
@Slf4j
public class RateLimitAspect {

    private static final Duration IDLE_EXPIRY = Duration.ofHours(1);
    static final String PREFIX = "byu:rate-limit:";

    private final RedissonClient redisson;

    public RateLimitAspect(RedissonClient redisson) {
        this.redisson = redisson;
    }

    @Before(value = "@annotation(policy)", argNames = "call,policy")
    public void checkLimit(JoinPoint call, RateLimit policy) {
        User user = Arrays.stream(call.getArgs()).filter(User.class::isInstance).map(User.class::cast)
                .findFirst().orElseThrow(() -> new BusinessException(ErrorCode.NOT_LOGIN_ERROR));
        if (user.getId() == null || user.getId() <= 0) {
            throw new BusinessException(ErrorCode.NOT_LOGIN_ERROR);
        }

        Duration interval = Duration.ofSeconds(policy.intervalSeconds());
        Duration keepAlive = interval.compareTo(IDLE_EXPIRY) > 0 ? interval : IDLE_EXPIRY;
        // 策略参数进入键名，调整额度时会启用新桶，旧桶随后过期。
        String key = PREFIX + policy.key() + ':' + policy.permits() + ':' + policy.intervalSeconds() + ":user:" + user.getId();
        try {
            var limiter = redisson.getRateLimiter(key);
            // 只初始化新桶。OVERALL 让所有后端实例共享这名用户的额度。
            limiter.trySetRate(RateType.OVERALL, policy.permits(), interval, keepAlive);
            if (!limiter.tryAcquire()) {
                throw new BusinessException(ErrorCode.TOO_MANY_REQUEST, policy.message());
            }
        } catch (RedisException error) {
            log.warn("无法检查限流策略 {}", policy.key(), error);
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "AI 限流服务暂不可用，请稍后再试");
        }
    }
}
