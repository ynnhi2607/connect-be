package com.connect.api.messaging;

import static com.connect.api.messaging.MessagingTestSupport.generalChannel;
import static com.connect.api.messaging.MessagingTestSupport.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.connect.api.support.IntegrationTest;
import com.connect.api.support.TestBrowser;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class MessageMutationTests extends IntegrationTest {

    private Session ana;
    private Session bob;
    private String channelId;

    @BeforeEach
    void setUp() {
        ana = signUp("Ana");
        bob = signUp("Bob");
        channelId = generalChannel(ana);
        String serverId = ana.browser().get("/api/v1/channels/" + channelId).json().get("serverId").asString();
        String token = ana.browser().post("/api/v1/servers/" + serverId + "/invites",
                Map.of("expiresInHours", 24, "maxUses", 0)).assertStatus(201).json().get("token").asString();
        bob.browser().post("/api/v1/invites/" + token + "/join", null).assertStatus(200);
    }

    private String messagePath(JsonNode message) {
        return "/api/v1/channels/" + channelId + "/messages/" + message.get("id").asString();
    }

    private static Map<String, String> key() {
        return Map.of("Idempotency-Key", UUID.randomUUID().toString());
    }

    private TestBrowser.Response edit(TestBrowser browser, JsonNode message, String ifMatch, String body) {
        return browser.exchange("PATCH", messagePath(message), Map.of("body", body),
                Map.of("Idempotency-Key", UUID.randomUUID().toString(), "If-Match", ifMatch));
    }

    private TestBrowser.Response react(TestBrowser browser, JsonNode message, String method, String emoji) {
        return browser.exchange(method, messagePath(message) + "/reactions/"
                + URLEncoder.encode(emoji, StandardCharsets.UTF_8), null, key());
    }

    private JsonNode history(TestBrowser browser) {
        return browser.get("/api/v1/channels/" + channelId + "/messages").assertStatus(200).json();
    }

    @Test
    void theAuthorEditsTheCurrentVersion() {
        JsonNode message = send(ana.browser(), channelId, "helo").assertStatus(201).json();

        var response = edit(ana.browser(), message, "\"1\"", "hello").assertStatus(200);

        assertThat(response.header("ETag")).hasValue("\"2\"");
        JsonNode edited = response.json();
        assertThat(edited.get("body").asString()).isEqualTo("hello");
        assertThat(edited.get("version").asInt()).isEqualTo(2);
        assertThat(edited.get("editedAt").isNull()).isFalse();
        assertThat(edited.get("seq").asString()).as("position in history never changes").isEqualTo("1");
        JsonNode page = history(bob.browser());
        assertThat(page.get("messages").get(0).get("body").asString()).isEqualTo("hello");
        assertThat(page.get("head").asString()).as("the edit is its own channel event").isEqualTo("2");
    }

    @Test
    void editsNeedIfMatchAndAreRejectedOnAStaleVersion() {
        JsonNode message = send(ana.browser(), channelId, "v1").assertStatus(201).json();
        edit(ana.browser(), message, "1", "v2").assertStatus(200);

        assertThat(edit(ana.browser(), message, "1", "lost update").assertStatus(409).json().get("code").asString())
                .isEqualTo("version_conflict");
        assertThat(ana.browser().exchange("PATCH", messagePath(message), Map.of("body", "x"), key())
                .assertStatus(428).json().get("code").asString()).isEqualTo("if_match_required");
        assertThat(edit(ana.browser(), message, "abc", "x").assertStatus(422).json().get("code").asString())
                .isEqualTo("invalid_if_match");
    }

    @Test
    void anUnchangedEditIsANoOpWithoutAnEvent() {
        JsonNode message = send(ana.browser(), channelId, "same").assertStatus(201).json();

        JsonNode result = edit(ana.browser(), message, "1", "  same  ").assertStatus(200).json();

        assertThat(result.get("version").asInt()).isEqualTo(1);
        assertThat(history(ana.browser()).get("head").asString()).isEqualTo("1");
    }

    @Test
    void onlyTheAuthorEditsEvenModeratorsCannot() {
        JsonNode bobsMessage = send(bob.browser(), channelId, "bob wrote this").assertStatus(201).json();

        assertThat(edit(ana.browser(), bobsMessage, "1", "owner rewrote it").assertStatus(403).json()
                .get("code").asString()).isEqualTo("not_message_author");
    }

    @Test
    void deletionTombstonesTheMessageAndRepeatingItIsANoOp() {
        JsonNode message = send(ana.browser(), channelId, "secret").assertStatus(201).json();
        react(bob.browser(), message, "PUT", "👍").assertStatus(200);

        JsonNode deleted = ana.browser().exchange("DELETE", messagePath(message), null, key()).assertStatus(200).json();

        assertThat(deleted.get("deleted").asBoolean()).isTrue();
        assertThat(deleted.get("body").asString()).isEmpty();
        assertThat(deleted.get("reactions")).isEmpty();
        String headAfterDelete = history(ana.browser()).get("head").asString();

        ana.browser().exchange("DELETE", messagePath(message), null, key()).assertStatus(200);
        assertThat(history(ana.browser()).get("head").asString()).isEqualTo(headAfterDelete);
        assertThat(edit(ana.browser(), message, "3", "revive").assertStatus(409).json().get("code").asString())
                .isEqualTo("message_deleted");
        JsonNode tombstone = history(bob.browser()).get("messages").get(0);
        assertThat(tombstone.get("deleted").asBoolean()).isTrue();
        assertThat(tombstone.get("body").asString()).isEmpty();
    }

    @Test
    void membersDeleteTheirOwnMessagesAndModeratorsDeleteAnyone() {
        JsonNode anasMessage = send(ana.browser(), channelId, "owner message").assertStatus(201).json();
        JsonNode bobsMessage = send(bob.browser(), channelId, "member message").assertStatus(201).json();

        assertThat(bob.browser().exchange("DELETE", messagePath(anasMessage), null, key()).assertStatus(403).json()
                .get("code").asString()).isEqualTo("cannot_delete_message");
        ana.browser().exchange("DELETE", messagePath(bobsMessage), null, key()).assertStatus(200);
    }

    @Test
    void reactionsFollowDesiredStateAndAreReportedPerViewer() {
        JsonNode message = send(ana.browser(), channelId, "react to me").assertStatus(201).json();

        react(ana.browser(), message, "PUT", "👍").assertStatus(200);
        JsonNode afterBob = react(bob.browser(), message, "PUT", "👍").assertStatus(200).json();
        assertThat(afterBob.get("reactions").get(0).get("count").asLong()).isEqualTo(2);
        assertThat(afterBob.get("reactions").get(0).get("me").asBoolean()).isTrue();
        String head = history(ana.browser()).get("head").asString();

        react(bob.browser(), message, "PUT", "👍").assertStatus(200);
        assertThat(history(ana.browser()).get("head").asString()).as("adding twice allocates nothing").isEqualTo(head);

        JsonNode afterRemove = react(bob.browser(), message, "DELETE", "👍").assertStatus(200).json();
        assertThat(afterRemove.get("reactions").get(0).get("count").asLong()).isEqualTo(1);
        assertThat(afterRemove.get("reactions").get(0).get("me").asBoolean()).isFalse();
        react(bob.browser(), message, "DELETE", "👍").assertStatus(200);

        JsonNode anasView = history(ana.browser()).get("messages").get(0).get("reactions").get(0);
        assertThat(anasView.get("emoji").asString()).isEqualTo("👍");
        assertThat(anasView.get("me").asBoolean()).isTrue();
    }

    @Test
    void reactionInputIsValidatedAndBounded() {
        JsonNode message = send(ana.browser(), channelId, "limits").assertStatus(201).json();

        assertThat(react(ana.browser(), message, "PUT", "abc").assertStatus(422).json().get("code").asString())
                .isEqualTo("invalid_emoji");
        react(ana.browser(), message, "PUT", "👨‍👩‍👧").assertStatus(200);

        List<String> emoji = List.of("😀", "😁", "😂", "🤣", "😃", "😄", "😅", "😆", "😉", "😊",
                "😋", "😎", "😍", "😘", "🥰", "😗", "😙", "😚", "🙂");
        emoji.forEach(e -> react(ana.browser(), message, "PUT", e).assertStatus(200));
        assertThat(react(bob.browser(), message, "PUT", "🤩").assertStatus(409).json().get("code").asString())
                .isEqualTo("too_many_reactions");
        // An emoji that is already on the message does not count against the limit.
        react(bob.browser(), message, "PUT", "😀").assertStatus(200);
    }

    @Test
    void retryingAMutationReplaysItsResult() {
        JsonNode message = send(ana.browser(), channelId, "before").assertStatus(201).json();
        Map<String, String> headers = Map.of("Idempotency-Key", UUID.randomUUID().toString(), "If-Match", "1");

        JsonNode first = ana.browser().exchange("PATCH", messagePath(message), Map.of("body", "after"), headers)
                .assertStatus(200).json();
        var retry = ana.browser().exchange("PATCH", messagePath(message), Map.of("body", "after"), headers)
                .assertStatus(200);

        assertThat(retry.header("Idempotent-Replayed")).hasValue("true");
        assertThat(retry.json()).isEqualTo(first);
    }
}
