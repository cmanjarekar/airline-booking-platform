package dev.chetan.airline.shopping;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

/** Stores values in Redis as JSON, which can be read with redis-cli and survives changes to the Java classes. */
@Component
class JsonCache {

    private final StringRedisTemplate redis;
    private final ObjectMapper json;

    JsonCache(StringRedisTemplate redis, ObjectMapper json) {
        this.redis = redis;
        this.json = json;
    }

    <T> Optional<T> get(String key, Class<T> type) {
        String value = redis.opsForValue().get(key);
        if (value == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(json.readValue(value, type));
        } catch (JsonProcessingException e) {
            return Optional.empty(); // written by an incompatible version: treat it as a miss
        }
    }

    void put(String key, Object value, Duration lifetime) {
        try {
            redis.opsForValue().set(key, json.writeValueAsString(value), lifetime);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
