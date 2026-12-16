package com.connect.api.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.serializer.RedisSerializer;

@Configuration(proxyBeanMethods = false)
class SessionConfig {

    /** Picked up by Spring Session by name; see {@link LenientSessionSerializer}. */
    @Bean("springSessionDefaultRedisSerializer")
    RedisSerializer<Object> springSessionDefaultRedisSerializer() {
        return new LenientSessionSerializer(SessionConfig.class.getClassLoader());
    }
}
