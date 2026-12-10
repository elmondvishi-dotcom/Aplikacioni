package common;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One protocol message. On the wire it is a single JSON line:
 * {"type":"TASK","from":"TaskService","to":"SolverService","payload":{...}}
 *
 * The type is kept as a String so that the Coordinator can detect and
 * report unknown types instead of failing while parsing.
 */
public final class Message {

    private final String type;
    private final String from;
    private final String to;
    private final Map<String, Object> payload;

    public Message(String type, String from, String to, Map<String, Object> payload) {
        this.type = type;
        this.from = from;
        this.to = to;
        this.payload = payload == null ? new LinkedHashMap<>() : new LinkedHashMap<>(payload);
    }

    /** Creates a message with an empty payload. Use with(...) to add fields. */
    public static Message of(MessageType type, String from, String to) {
        return new Message(type.name(), from, to, null);
    }

    /** Adds a payload field (builder style). */
    public Message with(String key, Object value) {
        payload.put(key, value);
        return this;
    }

    public Message withAll(Map<String, ?> values) {
        payload.putAll(values);
        return this;
    }

    /** Copy of this message with a different sender (used by the Coordinator to stop spoofing). */
    public Message withFrom(String newFrom) {
        return new Message(type, newFrom, to, payload);
    }

    public String getType() { return type; }
    public String getFrom() { return from; }
    public String getTo() { return to; }
    public Map<String, Object> getPayload() { return payload; }

    /** The parsed type, or null if the type is unknown. */
    public MessageType messageType() { return MessageType.parse(type); }

    // ---------------------------------------------------------------- payload helpers

    public String getString(String key) {
        Object v = payload.get(key);
        return v == null ? null : String.valueOf(v);
    }

    public int getInt(String key, int defaultValue) {
        Object v = payload.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
                // fall through to default
            }
        }
        return defaultValue;
    }

    public long getLong(String key, long defaultValue) {
        Object v = payload.get(key);
        if (v instanceof Number n) return n.longValue();
        if (v instanceof String s) {
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException ignored) {
                // fall through to default
            }
        }
        return defaultValue;
    }

    public boolean getBoolean(String key) {
        Object v = payload.get(key);
        if (v instanceof Boolean b) return b;
        return v != null && "true".equalsIgnoreCase(String.valueOf(v));
    }

    // ---------------------------------------------------------------- JSON conversion

    public String toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", type);
        m.put("from", from);
        m.put("to", to);
        m.put("payload", payload);
        return Json.stringify(m);
    }

    /**
     * Parses one JSON line into a Message.
     * @throws IllegalArgumentException if the JSON is invalid or required fields are missing
     */
    @SuppressWarnings("unchecked")
    public static Message fromJson(String line) {
        Object parsed = Json.parse(line);
        if (!(parsed instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("a message must be a JSON object");
        }
        Object type = map.get("type");
        if (!(type instanceof String) || ((String) type).isBlank()) {
            throw new IllegalArgumentException("missing 'type' field");
        }
        Object payload = map.get("payload");
        if (payload != null && !(payload instanceof Map)) {
            throw new IllegalArgumentException("'payload' must be a JSON object");
        }
        return new Message((String) type, asString(map.get("from")), asString(map.get("to")),
                (Map<String, Object>) payload);
    }

    private static String asString(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    @Override
    public String toString() {
        return toJson();
    }
}
