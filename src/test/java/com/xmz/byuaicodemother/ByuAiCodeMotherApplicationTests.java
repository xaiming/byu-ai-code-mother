package com.xmz.byuaicodemother;

import com.xmz.byuaicodemother.constant.UserConstant;
import com.xmz.byuaicodemother.model.entity.User;
import dev.langchain4j.community.store.memory.chat.redis.RedisChatMemoryStore;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.session.data.redis.RedisSessionRepository;
import org.springframework.session.web.http.SessionRepositoryFilter;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
class ByuAiCodeMotherApplicationTests {

    @Resource
    private RedisChatMemoryStore redisChatMemoryStore;

    @Resource
    private ApplicationContext applicationContext;
    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private Environment environment;

    @Test
    void contextLoads() {
        assertInstanceOf(RedisSessionRepository.class, applicationContext.getBean(SessionRepository.class));
        assertInstanceOf(SessionRepositoryFilter.class, applicationContext.getBean("springSessionRepositoryFilter"));
    }

    @Test
    @EnabledIfSystemProperty(named = "byu.redis.integration", matches = "true")
    void chatMemoryReadsAndWritesOnTheConfiguredRedisServer() {
        String id = "byu:test:chat-memory:" + UUID.randomUUID();
        var message = UserMessage.from("Redis 对话记忆测试");
        var memory = MessageWindowChatMemory.builder().id(id).maxMessages(20)
                .chatMemoryStore(redisChatMemoryStore).build();
        try {
            memory.add(message);
            assertEquals(List.of(message), memory.messages());
        } finally {
            memory.clear();
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "byu.redis.integration", matches = "true")
    void loginSessionIsStoredInRedisWithAnExpiry() {
        verifyLoginSession(applicationContext.getBean(RedisSessionRepository.class));
    }

    private <S extends Session> void verifyLoginSession(SessionRepository<S> repository) {
        S session = repository.createSession();
        String id = session.getId();
        session.setAttribute(UserConstant.USER_LOGIN_STATE, User.builder().id(1L).build());
        try {
            repository.save(session);
            S restored = repository.findById(id);
            assertNotNull(restored);
            User user = restored.getAttribute(UserConstant.USER_LOGIN_STATE);
            assertEquals(1L, user.getId());
            String namespace = environment.getRequiredProperty("spring.session.data.redis.namespace");
            Long ttl = stringRedisTemplate.getExpire(namespace + ":sessions:" + id);
            assertNotNull(ttl);
            assertTrue(ttl > 0 && ttl <= restored.getMaxInactiveInterval().toSeconds(), "登录会话应设置 Redis 过期时间");
        } finally {
            repository.deleteById(id);
        }
    }
}
