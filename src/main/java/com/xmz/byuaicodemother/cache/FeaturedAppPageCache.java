package com.xmz.byuaicodemother.cache;

import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.json.JSONUtil;
import com.mybatisflex.core.paginate.Page;
import com.xmz.byuaicodemother.model.dto.app.AppQueryRequest;
import com.xmz.byuaicodemother.model.vo.AppVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** 缓存热门精选分页，Redis 异常时仍可从数据库查询。 */
@Component
@Slf4j
public class FeaturedAppPageCache {

    static final String PREFIX = "byu:cache:featured-apps:v1:";
    static final String GENERATION_KEY = PREFIX + "generation";
    static final Duration TTL = Duration.ofMinutes(30);
    private static final int MAX_CACHED_PAGE = 10;

    private final StringRedisTemplate redis;
    private final JsonMapper json;

    public FeaturedAppPageCache(StringRedisTemplate redis, JsonMapper json) {
        this.redis = redis;
        this.json = json;
    }

    public Page<AppVO> getOrLoad(AppQueryRequest query, Supplier<Page<AppVO>> load) {
        if (query.getPageNum() > MAX_CACHED_PAGE || TransactionSynchronizationManager.isActualTransactionActive()) {
            return load.get();
        }
        String key = null;
        try {
            String generation = currentGeneration();
            if (generation != null) {
                key = PREFIX + generation + ':' + DigestUtil.sha256Hex(JSONUtil.toJsonStr(query));
                String payload = redis.opsForValue().get(key);
                if (payload != null) {
                    return json.readValue(payload, CachedPage.class).toPage();
                }
            }
        } catch (DataAccessException error) {
            log.warn("精选应用缓存读取失败，继续查询数据库", error);
            return load.get();
        } catch (JacksonException error) {
            log.warn("精选应用缓存解析失败，重新查询并回填", error);
        }

        Page<AppVO> page = load.get();
        if (key != null) {
            try {
                // 用查询前取得的版本写入，避免旧查询回填到新版本。
                var cached = new CachedPage(page.getPageNumber(), page.getPageSize(), page.getTotalRow(), page.getRecords());
                redis.opsForValue().set(key, json.writeValueAsString(cached), TTL);
            } catch (DataAccessException | JacksonException error) {
                log.warn("精选应用缓存回填失败", error);
            }
        }
        return page;
    }

    public void invalidateAfterCommit() {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    invalidate();
                }
            });
        } else {
            invalidate();
        }
    }

    private String currentGeneration() {
        var values = redis.opsForValue();
        String generation = values.get(GENERATION_KEY);
        if (generation != null) return generation;
        String initial = UUID.randomUUID().toString();
        return Boolean.TRUE.equals(values.setIfAbsent(GENERATION_KEY, initial)) ? initial : values.get(GENERATION_KEY);
    }

    private void invalidate() {
        try {
            // 更新一个 Redis 键，让所有分页立即切换版本，旧键到期自动删除。
            redis.opsForValue().set(GENERATION_KEY, UUID.randomUUID().toString());
        } catch (DataAccessException error) {
            log.warn("精选应用缓存失效失败，旧分页将按 TTL 自动过期", error);
        }
    }

    private record CachedPage(long pageNumber, long pageSize, long totalRow, List<AppVO> records) {
        Page<AppVO> toPage() {
            Page<AppVO> page = new Page<>(pageNumber, pageSize, totalRow);
            page.setRecords(records);
            return page;
        }
    }
}
