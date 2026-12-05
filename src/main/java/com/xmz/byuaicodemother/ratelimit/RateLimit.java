package com.xmz.byuaicodemother.ratelimit;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** 按方法参数中的登录用户限流。同名策略和配置使用同一份用户额度。 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RateLimit {

    String key();

    int permits();

    int intervalSeconds();

    String message() default "请求过于频繁，请稍后再试";
}
