package task;

import common.Config;
import common.CoordinatorClient;
import common.Log;
import common.Message;
import common.MessageType;
import common.Scoreboards;
import common.ServiceNames;
import common.Task;
import common.TaskType;

import java.io.BufferedReader;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Task Service: creates tasks and sends them through the Coordinator.
 *
 * For every task it sends two TASK messages (in this order, on the same socket):
 *   1. to "ScoreService"  - includes the correctAnswer (the answer key)
 *   2. to "SolverService" - without the answer (the question for the players)
 * The Coordinator handles one connection on one thread, so the order is preserved and the
 * Score Service always knows the answer before any solver can reply.
 *
 *   java -cp battle.jar task.TaskServiceMain coordinator.host=192.168.1.10
 */
public final class TaskServiceMain {

    private static final int HISTORY_SIZE = 30;

    private final CoordinatorClient client;
    private final TaskFactory factory = new TaskFactory();
    private final Deque<TaskFactory.GeneratedTask> history = new ConcurrentLinkedDeque<>();
    private final Map<String, Queue<String>> resultsByTask = new ConcurrentHashMap<>();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "auto-generator");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean autoMode;
    /** Pauses the generator while the user is typing a task, so the prompts are not interrupted. */
    private final AtomicBoolean typing = new AtomicBoolean(false);
    private final int autoIntervalSeconds;

    private TaskServiceMain(Config cfg) {
        String host = cfg.require("coordinator.host");
        int port = cfg.getInt("coordinator.port", 5000);
        this.autoIntervalSeconds = Math.max(5, cfg.getInt("task.autoIntervalSeconds", 25));
        this.autoMode = new AtomicBoolean(cfg.getBoolean("task.autoStart", true));
        this.client = new CoordinatorClient(host, port, ServiceNames.TASK_SERVICE, ServiceNames.TASK_SERVICE,
                Map.of(), this::onMessage);
    }

    public static void main(String[] args) {
        Log.init("TASK");
        TaskServiceMain app;
        try {
            app = new TaskServiceMain(Config.load(args));
        } catch (IllegalStateException e) {
            Log.error(e.getMessage());
            System.exit(1);
            return;
        }
        app.start();
    }

    private void start() {
        client.start();
        scheduler.scheduleAtFixedRate(this::autoGenerate, autoIntervalSeconds, autoIntervalSeconds, TimeUnit.SECONDS);
        Log.info("Automatic task generation is " + (autoMode.get() ? "ON" : "OFF")
                + " (every " + autoIntervalSeconds + " s). Type 'help' for commands.");
        console();
    }

    // ------------------------------------------------------------------ sending tasks

    /** Runs on the scheduler thread. Catches everything so the schedule never stops. */
    private void autoGenerate() {
        try {
            if (!autoMode.get() || typing.get()) return;
            if (!client.isConnected()) {
                Log.warn("Auto task skipped - not connected to the Coordinator");
                return;
            }
            publish(factory.random());
        } catch (RuntimeException e) {
            Log.error("Auto-generator error: " + e);
        }
    }

    private void publish(TaskFactory.GeneratedTask generated) {
        Task task = generated.task();
        if (!client.isConnected()) {
            Log.warn("Cannot send task " + task.id() + " - not connected to the Coordinator");
            return;
        }
        Log.info("NEW TASK " + task + "  correct answer: \"" + generated.correctAnswer() + "\"");

        Message answerKey = Message.of(MessageType.TASK, ServiceNames.TASK_SERVICE, ServiceNames.SCORE_SERVICE)
                .withAll(task.toPayload())
                .with("correctAnswer", generated.correctAnswer());
        Message question = Message.of(MessageType.TASK, ServiceNames.TASK_SERVICE, ServiceNames.SOLVER_SERVICE)
                .withAll(task.toPayload());

        boolean keySent = client.send(answerKey);
        boolean taskSent = client.send(question);
        if (keySent && taskSent) {
            Log.info("  sent answer key -> ScoreService and task -> SolverService (via Coordinator)");
        }
        history.addFirst(generated);
        while (history.size() > HISTORY_SIZE) history.pollLast();
    }

    // ------------------------------------------------------------------ incoming messages

    private void onMessage(Message m) {
        MessageType type = m.messageType();
        if (type == null) return;
        switch (type) {
            case RESULT -> {
                String taskId = m.getString("taskId");
                String summary = m.getString("player") + ": " + m.getString("status");
                resultsByTask.computeIfAbsent(taskId, k -> new ConcurrentLinkedQueue<>()).add(summary);
                Log.info("RESULT task " + taskId + " -> player '" + m.getString("player") + "' "
                        + m.getString("status") + " (+" + m.getInt("pointsAwarded", 0)
                        + " pts, total " + m.getInt("totalScore", 0) + ")");
            }
            case ERROR -> Log.warn("ERROR from " + m.getFrom() + ": " + m.getString("reason")
                    + (m.getString("taskId") != null ? " (task " + m.getString("taskId") + ")" : ""));
            case SCOREBOARD -> {
                Map<String, Integer> board = Scoreboards.fromPayload(m);
                if (board != null) Log.block(Scoreboards.format(board, "SCOREBOARD (from ScoreService)"));
            }
            default -> Log.warn("Ignoring unexpected " + m.getType() + " from " + m.getFrom());
        }
    }

    // ------------------------------------------------------------------ console

    private void console() {
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
        try {
            String line;
            while ((line = in.readLine()) != null) {
                String[] parts = line.trim().split("\\s+", 2);
                String cmd = parts[0].toLowerCase();
                String arg = parts.length > 1 ? parts[1].trim() : "";
                try {
                    switch (cmd) {
                        case "" -> { }
                        case "new" -> createInteractive(in);
                        case "random" -> randomCommand(arg);
                        case "burst" -> burst(arg);
                        case "auto" -> autoCommand(arg);
                        case "list" -> printHistory();
                        case "board" -> client.send(Message.of(MessageType.SCOREBOARD,
                                ServiceNames.TASK_SERVICE, ServiceNames.SCORE_SERVICE));
                        case "status" -> Log.info("Connected to Coordinator: " + client.isConnected()
                                + ", auto mode: " + (autoMode.get() ? "ON" : "OFF"));
                        case "help" -> printHelp();
                        case "quit", "exit" -> {
                            client.stop();
                            System.exit(0);
                        }
                        default -> Log.info("Unknown command '" + cmd + "' (type 'help')");
                    }
                } catch (IllegalArgumentException e) {
                    Log.warn("Invalid input: " + e.getMessage());
                }
            }
        } catch (EOFException e) {
            Log.warn("Console input ended");
        } catch (IOException e) {
            Log.warn("Console closed: " + e.getMessage());
        } finally {
            typing.set(false);
        }
        // stdin closed: the service keeps running (network + generator threads).
    }

    private void printHelp() {
        Log.block(List.of(
                "  Commands:",
                "    new              create a task step by step",
                "    random [TYPE]    send one random task (TYPE optional, e.g. random ARITHMETIC)",
                "    burst N          send N random tasks at once (to test parallel tasks)",
                "    auto on|off      automatic generation every " + autoIntervalSeconds + " s",
                "    list             recently sent tasks and their results",
                "    board            ask the ScoreService for the scoreboard (SCOREBOARD message)",
                "    status           connection status",
                "    quit             stop the Task Service"));
    }

    private void randomCommand(String arg) {
        if (arg.isEmpty()) {
            publish(factory.random());
            return;
        }
        TaskType type = TaskType.parse(arg);
        if (type == null) throw new IllegalArgumentException("unknown task type '" + arg + "'");
        publish(factory.random(type));
    }

    private void burst(String arg) {
        int n;
        try {
            n = arg.isEmpty() ? 3 : Integer.parseInt(arg);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("burst needs a number, e.g. burst 3");
        }
        n = Math.max(1, Math.min(n, 10));
        for (int i = 0; i < n; i++) publish(factory.random());
    }

    private void autoCommand(String arg) {
        switch (arg.toLowerCase()) {
            case "on" -> autoMode.set(true);
            case "off" -> autoMode.set(false);
            default -> throw new IllegalArgumentException("use 'auto on' or 'auto off'");
        }
        Log.info("Automatic task generation is now " + (autoMode.get() ? "ON" : "OFF"));
    }

    /** Asks the user for type, content, points and time limit; the correct answer is computed. */
    private void createInteractive(BufferedReader in) throws IOException {
        typing.set(true);
        try {
            List<String> menu = new ArrayList<>();
            menu.add("  Task types:");
            TaskType[] types = TaskType.values();
            for (int i = 0; i < types.length; i++) {
                menu.add(String.format("    %d. %-15s e.g. %s", i + 1, types[i], types[i].example()));
            }
            Log.block(menu);

            TaskType type = TaskType.parse(prompt(in, "  Type (1-6 or name): "));
            if (type == null) throw new IllegalArgumentException("unknown task type");
            String content = prompt(in, "  Content: ");
            int points = promptInt(in, "  Points [" + type.defaultPoints() + "]: ", type.defaultPoints());
            int time = promptInt(in, "  Time limit in seconds [" + type.defaultTimeLimit() + "]: ", type.defaultTimeLimit());

            TaskFactory.GeneratedTask generated = factory.create(type, content, points, time);
            publish(generated);
        } finally {
            typing.set(false);
        }
    }

    private static String prompt(BufferedReader in, String text) throws IOException {
        System.out.print(text);
        System.out.flush();
        String line = in.readLine();
        if (line == null) throw new EOFException();
        return line.trim();
    }

    private static int promptInt(BufferedReader in, String text, int defaultValue) throws IOException {
        String v = prompt(in, text);
        if (v.isEmpty()) return defaultValue;
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("'" + v + "' is not a number");
        }
    }

    private void printHistory() {
        List<String> lines = new ArrayList<>();
        lines.add("  Recently sent tasks (newest first):");
        for (TaskFactory.GeneratedTask g : history) {
            Queue<String> results = resultsByTask.get(g.task().id());
            lines.add("    " + g.task() + " answer=\"" + g.correctAnswer() + "\"  results: "
                    + (results == null ? "-" : String.join(", ", results)));
        }
        if (history.isEmpty()) lines.add("    (none yet)");
        Log.block(lines);
    }
}
