package com.connect.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.connect.api.support.IntegrationTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * The committed {@code contracts/openapi.yaml} is the contract the frontend generates its types from.
 * This test fails when the API changes without the contract being regenerated, so every API change is
 * visible in review. Regenerate with {@code ./gradlew test -PupdateContract}.
 */
class OpenApiContractTests extends IntegrationTest {

    private static final Path CONTRACT = Path.of(System.getProperty("contractFile", "../contracts/openapi.yaml"));

    @Test
    void committedContractMatchesTheRunningApi() throws IOException {
        String actual = browser().get("/v3/api-docs.yaml", "application/vnd.oai.openapi").assertStatus(200).raw().body();

        if (Boolean.getBoolean("updateContract")) {
            Files.createDirectories(CONTRACT.getParent());
            Files.writeString(CONTRACT, actual, StandardCharsets.UTF_8);
        }

        assertThat(CONTRACT).as("contracts/openapi.yaml is missing; run ./gradlew test -PupdateContract").exists();
        assertThat(actual)
                .as("API changed; run ./gradlew test -PupdateContract and commit contracts/openapi.yaml")
                .isEqualTo(Files.readString(CONTRACT, StandardCharsets.UTF_8));
    }
}
