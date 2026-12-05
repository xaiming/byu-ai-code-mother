package com.xmz.byuaicodemother.cache;

import com.mybatisflex.core.paginate.Page;
import com.xmz.byuaicodemother.model.dto.app.AppQueryRequest;
import com.xmz.byuaicodemother.model.vo.AppVO;
import com.xmz.byuaicodemother.model.vo.UserVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FeaturedAppPageCacheTest {

    private final Map<String, String> stored = new HashMap<>();
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final FeaturedAppPageCache cache = new FeaturedAppPageCache(redis, JsonMapper.builder().build());

    @BeforeEach
    void mockRedis() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenAnswer(call -> stored.get(call.getArgument(0)));
        when(values.setIfAbsent(anyString(), anyString())).thenAnswer(call ->
                stored.putIfAbsent(call.getArgument(0), call.getArgument(1)) == null);
        doAnswer(call -> stored.put(call.getArgument(0), call.getArgument(1)))
                .when(values).set(eq(FeaturedAppPageCache.GENERATION_KEY), anyString());
        doAnswer(call -> stored.put(call.getArgument(0), call.getArgument(1)))
                .when(values).set(anyString(), anyString(), eq(FeaturedAppPageCache.TTL));
    }

    @Test
    void cachesTypedPagesForFiveMinutesAndSeparatesPaginationAndSearch() {
        var query = new AppQueryRequest();
        var original = page("原始应用");
        cache.getOrLoad(query, () -> original);
        var hit = cache.getOrLoad(new AppQueryRequest(), () -> fail("重复请求应命中 Redis"));
        assertEquals(1, hit.getPageNumber());
        assertEquals(26, hit.getTotalRow());
        assertEquals(original.getRecords(), hit.getRecords());
        verify(values).set(anyString(), anyString(), eq(FeaturedAppPageCache.TTL));

        query.setPageNum(2);
        assertEquals("第二页", cache.getOrLoad(query, () -> page("第二页")).getRecords().getFirst().getAppName());
        query.setPageNum(1);
        query.setAppName("搜索");
        assertEquals("搜索结果", cache.getOrLoad(query, () -> page("搜索结果")).getRecords().getFirst().getAppName());
    }

    @Test
    void bypassesDeepPagesAndFallsBackWhenRedisIsUnavailable() {
        var query = new AppQueryRequest();
        query.setPageNum(11);
        assertEquals("数据库", cache.getOrLoad(query, () -> page("数据库")).getRecords().getFirst().getAppName());
        verifyNoInteractions(values);

        query.setPageNum(1);
        when(values.get(FeaturedAppPageCache.GENERATION_KEY)).thenThrow(new RedisConnectionFailureException("测试断线"));
        assertEquals("数据库", cache.getOrLoad(query, () -> page("数据库")).getRecords().getFirst().getAppName());
    }

    @Test
    void lateOldReadCannotRepopulateTheNewGeneration() {
        var query = new AppQueryRequest();
        cache.getOrLoad(query, () -> {
            cache.invalidateAfterCommit();
            return page("旧结果");
        });
        assertEquals("新结果", cache.getOrLoad(query, () -> page("新结果")).getRecords().getFirst().getAppName());
        assertEquals("新结果", cache.getOrLoad(query, () -> fail("新版本应命中")).getRecords().getFirst().getAppName());
    }

    @Test
    void invalidatesOnlyAfterTransactionCommit() {
        var query = new AppQueryRequest();
        cache.getOrLoad(query, () -> page("旧结果"));
        String oldGeneration = stored.get(FeaturedAppPageCache.GENERATION_KEY);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
        try {
            cache.invalidateAfterCommit();
            assertEquals(oldGeneration, stored.get(FeaturedAppPageCache.GENERATION_KEY));
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            assertNotEquals(oldGeneration, stored.get(FeaturedAppPageCache.GENERATION_KEY));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        assertEquals("新结果", cache.getOrLoad(query, () -> page("新结果")).getRecords().getFirst().getAppName());
    }

    private Page<AppVO> page(String name) {
        var app = new AppVO();
        app.setId(486460970235887616L);
        app.setAppName(name);
        app.setCreateTime(LocalDateTime.of(2026, 12, 4, 18, 30));
        app.setDeployUrl("http://127.0.0.1:8081/example/");
        var author = new UserVO();
        author.setId(486460991224184832L);
        author.setUserName("创建者");
        app.setUser(author);
        var page = new Page<AppVO>(1, 10, 26);
        page.setRecords(List.of(app));
        return page;
    }
}
