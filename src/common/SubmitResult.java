package common;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;

/** Result of ScoreService.submitAnswer. Serializable so RMI can send it over the network. */
public final class SubmitResult implements Serializable {

    private static final long serialVersionUID = 1L;

    /** TOO_LATE = the answer was correct, but another player had already answered correctly first. */
    public enum Status { CORRECT, WRONG, TIMEOUT, TOO_LATE, ALREADY_ANSWERED, UNKNOWN_TASK, INVALID }

    private final String taskId;
    private final String player;
    private final Status status;
    private final int pointsAwarded;
    private final int totalScore;
    private final String correctAnswer;
    private final String givenAnswer;
    /** Player who answered this task correctly first (null while nobody has). */
    private final String winner;

    public SubmitResult(String taskId, String player, Status status, int pointsAwarded,
                        int totalScore, String correctAnswer, String givenAnswer) {
        this(taskId, player, status, pointsAwarded, totalScore, correctAnswer, givenAnswer, null);
    }

    public SubmitResult(String taskId, String player, Status status, int pointsAwarded,
                        int totalScore, String correctAnswer, String givenAnswer, String winner) {
        this.taskId = taskId;
        this.player = player;
        this.status = status;
        this.pointsAwarded = pointsAwarded;
        this.totalScore = totalScore;
        this.correctAnswer = correctAnswer;
        this.givenAnswer = givenAnswer;
        this.winner = winner;
    }

    public String taskId() { return taskId; }
    public String player() { return player; }
    public Status status() { return status; }
    public int pointsAwarded() { return pointsAwarded; }
    public int totalScore() { return totalScore; }
    public String correctAnswer() { return correctAnswer; }
    public String givenAnswer() { return givenAnswer; }
    public String winner() { return winner; }

    /** Fields for the payload of a RESULT message. */
    public Map<String, Object> toPayload() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("taskId", taskId);
        m.put("player", player);
        m.put("status", status.name());
        m.put("pointsAwarded", pointsAwarded);
        m.put("totalScore", totalScore);
        m.put("correctAnswer", correctAnswer);
        m.put("givenAnswer", givenAnswer);
        m.put("winner", winner);
        return m;
    }

    @Override
    public String toString() {
        return status + " (task " + taskId + ", player " + player + ", +" + pointsAwarded + ", total " + totalScore + ")";
    }
}
