package common;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A task as seen by the players. The correct answer is deliberately NOT part of this
 * class: it only travels from the Task Service to the Score Service.
 */
public final class Task {

    private final String id;
    private final TaskType type;
    private final String content;
    private final int points;
    private final int timeLimitSeconds;

    public Task(String id, TaskType type, String content, int points, int timeLimitSeconds) {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("task id is missing");
        if (type == null) throw new IllegalArgumentException("task type is missing or unknown");
        if (content == null || content.isBlank()) throw new IllegalArgumentException("task content is empty");
        if (points <= 0) throw new IllegalArgumentException("points must be positive");
        if (timeLimitSeconds <= 0 || timeLimitSeconds > 3600) {
            throw new IllegalArgumentException("time limit must be between 1 and 3600 seconds");
        }
        this.id = id;
        this.type = type;
        this.content = content;
        this.points = points;
        this.timeLimitSeconds = timeLimitSeconds;
    }

    public String id() { return id; }
    public TaskType type() { return type; }
    public String content() { return content; }
    public int points() { return points; }
    public int timeLimitSeconds() { return timeLimitSeconds; }

    /** Fields put into the JSON payload of a TASK message. */
    public Map<String, Object> toPayload() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("taskId", id);
        m.put("taskType", type.name());
        m.put("content", content);
        m.put("points", points);
        m.put("timeLimitSeconds", timeLimitSeconds);
        m.put("instruction", type.instruction());
        return m;
    }

    /** Reads a task from a TASK message. Throws IllegalArgumentException if fields are invalid. */
    public static Task fromMessage(Message m) {
        return new Task(m.getString("taskId"), TaskType.parse(m.getString("taskType")),
                m.getString("content"), m.getInt("points", 0), m.getInt("timeLimitSeconds", 0));
    }

    @Override
    public String toString() {
        return id + " [" + type + "] \"" + content + "\" (" + points + " pts, " + timeLimitSeconds + " s)";
    }
}
