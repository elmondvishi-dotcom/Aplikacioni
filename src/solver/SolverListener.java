package solver;

import common.Message;

import java.util.Map;

/**
 * Events from SolverCore to a user interface (console or GUI).
 * Methods are called from network/worker threads: a GUI must switch to its own thread.
 */
interface SolverListener {

    /** A worker picked up a task and its timer started. */
    void taskOpened(ActiveTask task);

    /** A task was answered or timed out; the answer is about to be sent. */
    void taskClosed(ActiveTask task, String answer, boolean timedOut);

    /** RESULT message from the Score Service. */
    void resultReceived(Message result);

    /** Scoreboard from RMI or from a SCOREBOARD message. */
    void scoreboardReceived(Map<String, Integer> board, String source);

    /** An ERROR message (already logged). */
    void errorReceived(String text);
}
