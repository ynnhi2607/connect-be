package com.connect.api.calls;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Call state in Redis, so any node can serve either party. Every transition is one Lua script, so two
 * tabs answering at once, a hang-up racing an answer, or a timeout racing a hang-up all resolve to one
 * outcome. A per-user lock ({@code call:user:{id}}) keeps each person in at most one call. Keys expire
 * (ring timeout + margin while ringing, the maximum duration while active), so a crashed node cannot
 * leave anyone "busy" forever.
 */
@Component
public class CallStore {

    /** A call as stored. {@code calleeConnection} is empty until someone answers. */
    /** @param acceptedAt epoch millis when the callee answered, 0 while ringing */
    public record Call(UUID id, UUID channelId, UUID callerId, String callerConnection, UUID calleeId,
            String calleeConnection, String state, boolean video, long acceptedAt) {

        public boolean ringing() {
            return "ringing".equals(state);
        }

        public boolean active() {
            return "active".equals(state);
        }
    }

    public enum StartResult { OK, CALLER_BUSY, CALLEE_BUSY }

    private static final RedisScript<String> START = RedisScript.of("""
            if redis.call('EXISTS', KEYS[1]) == 1 then return 'CALLER_BUSY' end
            if redis.call('EXISTS', KEYS[2]) == 1 then return 'CALLEE_BUSY' end
            redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
            redis.call('SET', KEYS[2], ARGV[1], 'PX', ARGV[2])
            redis.call('HSET', KEYS[3], 'state', 'ringing', 'channelId', ARGV[3], 'callerId', ARGV[4],
                       'callerConnection', ARGV[5], 'calleeId', ARGV[6], 'calleeConnection', '', 'video', ARGV[7])
            redis.call('PEXPIRE', KEYS[3], ARGV[2])
            return 'OK'""", String.class);

    private static final RedisScript<Long> ACCEPT = RedisScript.of("""
            if redis.call('HGET', KEYS[1], 'state') ~= 'ringing' then return 0 end
            if redis.call('HGET', KEYS[1], 'calleeId') ~= ARGV[2] then return 0 end
            redis.call('HSET', KEYS[1], 'state', 'active', 'calleeConnection', ARGV[1], 'acceptedAt', ARGV[4])
            for i = 1, 3 do redis.call('PEXPIRE', KEYS[i], ARGV[3]) end
            return 1""", Long.class);

    /** Deletes the call (only in the required state, if given) and the users' locks that still point to it. */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static final RedisScript<List<String>> END = (RedisScript) RedisScript.of("""
            local fields = redis.call('HGETALL', KEYS[1])
            if #fields == 0 then return {} end
            if ARGV[2] ~= '' and redis.call('HGET', KEYS[1], 'state') ~= ARGV[2] then return {} end
            redis.call('DEL', KEYS[1])
            for i = 2, 3 do
              if redis.call('GET', KEYS[i]) == ARGV[1] then redis.call('DEL', KEYS[i]) end
            end
            return fields""", List.class);

    private final StringRedisTemplate redis;

    CallStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public StartResult start(Call call, Duration ttl) {
        String result = redis.execute(START,
                List.of(userKey(call.callerId()), userKey(call.calleeId()), callKey(call.id())),
                call.id().toString(), Long.toString(ttl.toMillis()), call.channelId().toString(),
                call.callerId().toString(), call.callerConnection(), call.calleeId().toString(),
                Boolean.toString(call.video()));
        return StartResult.valueOf(result);
    }

    public Optional<Call> get(UUID callId) {
        Map<Object, Object> fields = redis.opsForHash().entries(callKey(callId));
        return fields.isEmpty() ? Optional.empty() : Optional.of(call(callId, stringify(fields)));
    }

    /** @return true if this connection answered first */
    public boolean accept(Call call, String connectionId, Duration ttl, long nowMillis) {
        Long accepted = redis.execute(ACCEPT,
                List.of(callKey(call.id()), userKey(call.callerId()), userKey(call.calleeId())),
                connectionId, call.calleeId().toString(), Long.toString(ttl.toMillis()), Long.toString(nowMillis));
        return accepted != null && accepted == 1;
    }

    /** Ends the call if it exists (and is in {@code requiredState}, if not null). */
    public Optional<Call> end(Call call, String requiredState) {
        List<String> fields = redis.execute(END,
                List.of(callKey(call.id()), userKey(call.callerId()), userKey(call.calleeId())),
                call.id().toString(), requiredState == null ? "" : requiredState);
        if (fields == null || fields.isEmpty()) {
            return Optional.empty();
        }
        Map<String, String> map = new HashMap<>();
        for (int i = 0; i + 1 < fields.size(); i += 2) {
            map.put(fields.get(i), fields.get(i + 1));
        }
        return Optional.of(call(call.id(), map));
    }

    /** The call this user is in or being rung for, if any. */
    public Optional<Call> currentCallOf(UUID userId) {
        String callId = redis.opsForValue().get(userKey(userId));
        return callId == null ? Optional.empty() : get(UUID.fromString(callId));
    }

    private static Call call(UUID id, Map<String, String> fields) {
        return new Call(id, UUID.fromString(fields.get("channelId")), UUID.fromString(fields.get("callerId")),
                fields.get("callerConnection"), UUID.fromString(fields.get("calleeId")),
                fields.getOrDefault("calleeConnection", ""), fields.get("state"),
                Boolean.parseBoolean(fields.get("video")), Long.parseLong(fields.getOrDefault("acceptedAt", "0")));
    }

    private static Map<String, String> stringify(Map<Object, Object> fields) {
        Map<String, String> map = new HashMap<>();
        fields.forEach((key, value) -> map.put(String.valueOf(key), String.valueOf(value)));
        return map;
    }

    private static String callKey(UUID callId) {
        return "call:" + callId;
    }

    private static String userKey(UUID userId) {
        return "call:user:" + userId;
    }
}
