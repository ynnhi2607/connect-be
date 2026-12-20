package com.connect.api.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.serializer.JdkSerializationRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.data.redis.serializer.SerializationException;

/**
 * Session attribute serializer that treats unreadable attributes as absent instead of failing the
 * request. Session attributes are JDK-serialised with fully qualified class names, so renaming or
 * moving a principal class (or a deploy with a different class version) would otherwise turn every
 * existing session into an HTTP 500. Dropping the attribute signs the user out once instead.
 */
final class LenientSessionSerializer implements RedisSerializer<Object> {

    private static final Logger log = LoggerFactory.getLogger(LenientSessionSerializer.class);

    private final JdkSerializationRedisSerializer delegate;

    LenientSessionSerializer(ClassLoader classLoader) {
        this.delegate = new JdkSerializationRedisSerializer(classLoader);
    }

    @Override
    public byte[] serialize(Object value) {
        return delegate.serialize(value);
    }

    @Override
    public Object deserialize(byte[] bytes) {
        try {
            return delegate.deserialize(bytes);
        } catch (SerializationException incompatible) {
            log.warn("Discarding a session attribute that can no longer be deserialized: {}",
                    rootMessage(incompatible));
            return null;
        }
    }

    private static String rootMessage(Throwable error) {
        Throwable root = error;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getClass().getSimpleName() + ": " + root.getMessage();
    }
}
