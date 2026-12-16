package com.connect.api.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class LenientSessionSerializerTests {

    record Probe(String value) implements Serializable {
    }

    private final LenientSessionSerializer serializer =
            new LenientSessionSerializer(LenientSessionSerializerTests.class.getClassLoader());

    @Test
    void roundTripsSerializableValues() {
        byte[] bytes = serializer.serialize(new Probe("hello"));

        assertThat(serializer.deserialize(bytes)).isEqualTo(new Probe("hello"));
    }

    @Test
    void attributesOfClassesThatNoLongerExistAreDroppedInsteadOfFailing() {
        // Same length class name, so the serialized stream stays well-formed; only the class is gone,
        // exactly what happens after a principal class is moved to another package.
        byte[] bytes = replace(serializer.serialize(new Probe("hello")), "$Probe", "$Prxbe");

        assertThat(serializer.deserialize(bytes)).isNull();
    }

    @Test
    void corruptBytesAreDroppedToo() {
        assertThat(serializer.deserialize("not a java stream".getBytes(StandardCharsets.UTF_8))).isNull();
    }

    private static byte[] replace(byte[] bytes, String from, String to) {
        byte[] target = from.getBytes(StandardCharsets.UTF_8);
        byte[] replacement = to.getBytes(StandardCharsets.UTF_8);
        outer:
        for (int i = 0; i <= bytes.length - target.length; i++) {
            for (int j = 0; j < target.length; j++) {
                if (bytes[i + j] != target[j]) {
                    continue outer;
                }
            }
            System.arraycopy(replacement, 0, bytes, i, replacement.length);
            return bytes;
        }
        throw new AssertionError("class name not found in serialized stream");
    }
}
