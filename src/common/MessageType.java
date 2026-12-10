package common;

/** All message types of the protocol. */
public enum MessageType {
    REGISTER,    // service -> Coordinator: "I am X"   | Coordinator -> service: registration acknowledged
    TASK,        // TaskService -> SolverService (question) and TaskService -> ScoreService (answer key)
    ANSWER,      // SolverService -> ScoreService
    RESULT,      // ScoreService -> SolverService (and a copy to TaskService)
    HEARTBEAT,   // Coordinator -> service every 5 s, service replies with HEARTBEAT
    ERROR,       // anyone -> anyone: something went wrong (missing target, invalid message, ...)
    SCOREBOARD;  // request (no "scores" in payload) or response (with "scores")

    /** Returns the matching type, or null if the text is not a known type. */
    public static MessageType parse(String text) {
        if (text == null) return null;
        try {
            return valueOf(text.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
