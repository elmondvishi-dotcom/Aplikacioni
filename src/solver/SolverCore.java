package solver;

import common.Config;
import common.CoordinatorClient;
import common.Log;
import common.Message;
import common.MessageType;
import common.Scoreboards;
import common.ServiceNames;
import common.Task;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The Solver's logic, shared by the console version (SolverMain) and the GUI (SolverGui).
 *
 * Threads:
 *  - "coordinator-link": receives messages and puts TASKs into a BlockingQueue (the task queue)
 *  - worker pool "worker-N": each worker takes one task from the queue, opens it, waits for
 *    the answer with a timeout and sends ANSWER (or TIMEOUT). N workers = N tasks at once.
 *  - the UI thread calls answerTask()/answerOldest() to hand the typed answer to the worker
 */
final class SolverCore {

    private final String player;
    private final String serviceName;
    private final int workerCount;
    private final CoordinatorClient client;
    private final ScoreClient scoreClient;
    private final SolverListener listener;

    /** Tasks received but not yet picked up by a worker. */
    private final BlockingQueue<Task> taskQueue = new LinkedBlockingQueue<>();
    /** Tasks currently open, ordered by number (oldest first). */
    private final ConcurrentSkipListMap<Integer, ActiveTask> activeTasks = new ConcurrentSkipListMap<>();
    private final Set<String> seenTaskIds = ConcurrentHashMap.newKeySet();
    private final AtomicInteger taskNumbers = new AtomicInteger();
    private final ExecutorService workers;

    /** @throws IllegalStateException if coordinator.host is not configured */
    SolverCore(Config cfg, String player, SolverListener listener) {
        // Fail fast instead of hanging if the RMI server is unreachable.
        System.setProperty("sun.rmi.transport.tcp.responseTimeout", "5000");
        this.player = player;
        this.serviceName = "Solver-" + player;
        this.listener = listener;
        this.workerCount = Math.max(1, cfg.getInt("solver.workers", 5));
        String host = cfg.require("coordinator.host");
        int port = cfg.getInt("coordinator.port", 5000);
        this.client = new CoordinatorClient(host, port, serviceName, ServiceNames.SOLVER_SERVICE,
                Map.of("player", player), this::onMessage);
        this.scoreClient = new ScoreClient(cfg.get("score.host", null), cfg.getInt("score.rmiPort", 1099));
        AtomicInteger n = new AtomicInteger();
        this.workers = Executors.newFixedThreadPool(workerCount, r -> {
            Thread t = new Thread(r, "worker-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    /** Returns a cleaned player name (letters, digits, _ and -), or null if it is not usable. */
    static String cleanPlayerName(String raw) {
        if (raw == null) return null;
        String p = raw.trim().replaceAll("[^A-Za-z0-9_-]", "");
        return (p.isEmpty() || p.length() > 30) ? null : p;
    }

    void start() {
        for (int i = 0; i < workerCount; i++) workers.execute(this::workerLoop);
        Log.info("Player '" + player + "' ready, " + workerCount + " worker threads (up to "
                + workerCount + " tasks at the same time)");
        if (scoreClient.isConfigured()) {
            Log.info("Scoreboard via RMI at " + scoreClient.address());
        } else {
            Log.info("score.host not set - scoreboard will be requested through the Coordinator");
        }
        client.start();
    }

    void stop() {
        client.stop();
        workers.shutdownNow();
    }

    String player() { return player; }
    int workerCount() { return workerCount; }
    boolean isConnected() { return client.isConnected(); }
    boolean rmiConfigured() { return scoreClient.isConfigured(); }
    Collection<ActiveTask> openTasks() { return activeTasks.values(); }
    int queuedCount() { return taskQueue.size(); }

    // ------------------------------------------------------------------ answers from the UI

    /** Answers task #number. Returns false if it is no longer open (answered or timed out). */
    boolean answerTask(int number, String text) {
        ActiveTask target = activeTasks.remove(number);
        if (target == null) return false;
        target.answer.complete(text); // wakes up the worker thread waiting for this task
        return true;
    }

    /** Answers the oldest open task. Returns it, or null if no task is open. */
    ActiveTask answerOldest(String text) {
        Map.Entry<Integer, ActiveTask> oldest = activeTasks.pollFirstEntry();
        if (oldest == null) return null;
        oldest.getValue().answer.complete(text);
        return oldest.getValue();
    }

    // ------------------------------------------------------------------ scoreboard

    /**
     * RMI first; if RMI is not configured or fails, asks through the Coordinator (the answer
     * then arrives later as a SCOREBOARD message). Blocking: GUIs call it on a background thread.
     */
    void refreshScoreboard() {
        if (scoreClient.isConfigured()) {
            try {
                listener.scoreboardReceived(scoreClient.getScoreboard(), "RMI");
                return;
            } catch (Exception e) {
                Log.warn("RMI call failed (" + e.getMessage() + ") - asking through the Coordinator instead");
            }
        }
        client.send(Message.of(MessageType.SCOREBOARD, serviceName, ServiceNames.SCORE_SERVICE));
    }

    /** Blocking RMI call getPlayerScore(player). */
    int myScoreViaRmi() throws Exception {
        if (!scoreClient.isConfigured()) throw new IllegalStateException("score.host is not configured");
        return scoreClient.getPlayerScore(player);
    }

    // ------------------------------------------------------------------ network side

    private void onMessage(Message m) {
        MessageType type = m.messageType();
        if (type == null) return;
        switch (type) {
            case TASK -> receiveTask(m);
            case RESULT -> listener.resultReceived(m);
            case ERROR -> {
                String text = m.getString("reason")
                        + (m.getString("taskId") != null ? " (task " + m.getString("taskId") + ")" : "");
                Log.warn("ERROR from " + m.getFrom() + ": " + text);
                listener.errorReceived(text);
            }
            case SCOREBOARD -> {
                Map<String, Integer> board = Scoreboards.fromPayload(m);
                if (board != null) listener.scoreboardReceived(board, "via Coordinator");
            }
            default -> Log.warn("Ignoring unexpected " + m.getType() + " from " + m.getFrom());
        }
    }

    /** Runs on the network thread: only validates and enqueues, never blocks. */
    private void receiveTask(Message m) {
        Task task;
        try {
            task = Task.fromMessage(m);
        } catch (IllegalArgumentException e) {
            Log.warn("Invalid TASK from " + m.getFrom() + ": " + e.getMessage());
            client.send(Message.of(MessageType.ERROR, serviceName, m.getFrom())
                    .with("reason", "Invalid task: " + e.getMessage())
                    .with("taskId", m.getString("taskId")));
            return;
        }
        if (!seenTaskIds.add(task.id())) return; // duplicate delivery, ignore
        Log.info("TASK received from " + m.getFrom() + ": " + task.id() + " [" + task.type() + "]");
        taskQueue.add(task);
        if (activeTasks.size() >= workerCount) {
            Log.info("All " + workerCount + " workers busy - task queued (" + taskQueue.size() + " waiting)");
        }
    }

    // ------------------------------------------------------------------ worker threads

    private void workerLoop() {
        while (!Thread.currentThread().isInterrupted()) {
            Task task;
            try {
                task = taskQueue.take(); // blocks until a task is available
            } catch (InterruptedException e) {
                return;
            }
            try {
                solve(task);
            } catch (RuntimeException e) {
                Log.error("Worker error on task " + task.id() + ": " + e);
            }
        }
    }

    /** Opens one task, waits for the answer or the time limit, then sends ANSWER. */
    private void solve(Task task) {
        ActiveTask at = new ActiveTask(taskNumbers.incrementAndGet(), task);
        activeTasks.put(at.number, at);
        safely(() -> listener.taskOpened(at));

        String answer;
        boolean timedOut = false;
        try {
            answer = at.answer.get(task.timeLimitSeconds(), TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            // remove() decides atomically who wins: the timeout or a last-second answer.
            if (activeTasks.remove(at.number, at)) {
                answer = ServiceNames.TIMEOUT_ANSWER;
                timedOut = true;
                Log.warn("TIME IS UP for task #" + at.number + " (" + task.id() + ") - sending TIMEOUT");
            } else {
                answer = at.answer.join(); // the UI removed it and is completing the answer
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            activeTasks.remove(at.number);
            return;
        } catch (ExecutionException e) {
            activeTasks.remove(at.number);
            return;
        }

        String finalAnswer = answer;
        boolean finalTimedOut = timedOut;
        safely(() -> listener.taskClosed(at, finalAnswer, finalTimedOut));

        long elapsedMs = System.currentTimeMillis() - at.startMillis;
        Message msg = Message.of(MessageType.ANSWER, serviceName, ServiceNames.SCORE_SERVICE)
                .with("taskId", task.id())
                .with("player", player)
                .with("answer", answer)
                .with("timedOut", timedOut)
                .with("elapsedMs", elapsedMs);
        // Log first: the RESULT can arrive (on the network thread) before send() even returns.
        Log.info("Sending ANSWER for task #" + at.number + " (" + task.id() + "): \"" + answer + "\" after "
                + String.format("%.1f", elapsedMs / 1000.0) + " s");
        if (!client.send(msg)) {
            Log.warn("Answer for task " + task.id() + " is lost because the Coordinator is offline");
        }
    }

    private static void safely(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException e) {
            Log.error("UI listener error: " + e);
        }
    }
}
