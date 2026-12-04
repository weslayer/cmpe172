package com.cmpe172.rental.config;

import com.cmpe172.rental.dto.PageResponse;
import com.cmpe172.rental.dto.SlotDto;
import com.cmpe172.rental.service.SlotService;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.cache.RedisCacheManagerBuilderCustomizer;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.interceptor.LoggingCacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;

// Redis-backed Spring Cache. Postgres stays the source of truth for availability and double-booking.
@Configuration
@EnableCaching
public class CacheConfig implements CachingConfigurer {

    // JSON values (readable in redis-cli); transactionAware delays an eviction inside a transaction until it commits.
    @Bean
    RedisCacheManagerBuilderCustomizer openSlotsCache(ObjectMapper mapper) {
        JavaType type = mapper.getTypeFactory().constructParametricType(PageResponse.class, SlotDto.class);
        return builder -> builder.transactionAware().withCacheConfiguration(SlotService.OPEN_SLOTS,
                builder.cacheDefaults().serializeValuesWith(
                        SerializationPair.fromSerializer(new Jackson2JsonRedisSerializer<>(mapper, type))));
    }

    // If Redis is down, log it and read from Postgres instead of failing the request.
    @Override
    public CacheErrorHandler errorHandler() {
        return new LoggingCacheErrorHandler();
    }
}
