package solver;

import common.Config;
import common.Log;
import common.Message;
import common.Scoreboards;
import common.Task;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Solver Service, console version. The logic (task queue, worker threads, time limits,
 * network) is in SolverCore; this class only reads the keyboard and prints.
 * For the graphical version run solver.SolverGui.
 *
 *   java -cp battle.jar solver.SolverMain coordinator.host=192.168.1.10 player=alice
 */
public final class SolverMain implements SolverListener {

    private static final Pattern TARGETED_ANSWER = Pattern.compile("^#(\\d+)\\s+(.+)$");

    private SolverCore core;

    public static void main(String[] args) throws IOException {
        Log.init("SOLVER");
        Config cfg = Config.load(args);
        BufferedReader console = new BufferedReader(new InputStreamReader(System.in));

        String player = SolverCore.cleanPlayerName(cfg.get("player", null));
        while (player == null) {
            System.out.print("Enter your player name (letters/digits): ");
            System.out.flush();
            String line = console.readLine();
            if (line == null) {
                Log.error("No player name given (use player=NAME)");
                System.exit(1);
            }
            player = SolverCore.cleanPlayerName(line);
        }
        Log.init("SOLVER:" + player);

        SolverMain app = new SolverMain();
        try {
            app.core = new SolverCore(cfg, player, app);
        } catch (IllegalStateException e) {
            Log.error(e.getMessage());
            System.exit(1);
            return;
        }
        app.core.start();
        app.printHelp();
        app.consoleLoop(console);
    }

    // ------------------------------------------------------------------ console input

    private void consoleLoop(BufferedReader console) {
        try {
            String line;
            while ((line = console.readLine()) != null) {
                String input = line.trim();
                if (input.isEmpty()) continue;
                if (input.startsWith("/")) {
                    command(input.toLowerCase());
                } else {
                    answer(input);
                }
            }
        } catch (IOException e) {
            Log.warn("Console closed: " + e.getMessage());
        }
        Log.warn("Console input ended - no more answers can be typed");
    }

    /** "text" answers the oldest open task; "#3 text" answers task #3. */
    private void answer(String input) {
        Matcher m = TARGETED_ANSWER.matcher(input);
        if (m.matches()) {
            int number = Integer.parseInt(m.group(1));
            if (!core.answerTask(number, m.group(2).trim())) {
                Log.warn("Task #" + number + " is not open (already answered or timed out). Type /list");
            }
        } else if (core.answerOldest(input) == null) {
            Log.info("No open task right now - waiting for tasks ...");
        }
    }

    private void command(String cmd) {
        switch (cmd) {
            case "/list" -> printOpenTasks();
            case "/board" -> core.refreshScoreboard();
            case "/me" -> {
                try {
                    Log.info("My score (RMI getPlayerScore): " + core.myScoreViaRmi() + " points");
                } catch (Exception e) {
                    Log.warn("RMI call failed: " + e.getMessage());
                }
            }
            case "/status" -> Log.info("Connected: " + core.isConnected() + ", open tasks: "
                    + core.openTasks().size() + ", queued: " + core.queuedCount());
            case "/help" -> printHelp();
            case "/quit", "/exit" -> {
                core.stop();
                System.exit(0);
            }
            default -> Log.info("Unknown command " + cmd + " (type /help)");
        }
    }

    private void printHelp() {
        Log.block(List.of(
                "  How to play:",
                "    <answer>         answer the oldest open task",
                "    #<n> <answer>    answer task number n (when several tasks are open)",
                "    /list            show open tasks and time left",
                "    /board           scoreboard (RMI getScoreboard)",
                "    /me              my score (RMI getPlayerScore)",
                "    /status          connection status",
                "    /quit            exit"));
    }

    private void printOpenTasks() {
        List<String> lines = new ArrayList<>();
        lines.add("  Open tasks (oldest first):");
        for (ActiveTask at : core.openTasks()) {
            lines.add(String.format("    #%-3d [%-14s] %-35s %3d s left, %d pts",
                    at.number, at.task.type(), at.task.content(), at.secondsLeft(), at.task.points()));
        }
        if (core.openTasks().isEmpty()) lines.add("    (none)");
        lines.add("  Waiting in queue: " + core.queuedCount());
        Log.block(lines);
    }

    // ------------------------------------------------------------------ SolverListener

    @Override
    public void taskOpened(ActiveTask at) {
        Task t = at.task;
        String instruction = t.type().instruction();
        List<String> lines = new ArrayList<>();
        lines.add("");
        lines.add("=================== NEW TASK #" + at.number + " ===================");
        lines.add("  Id: " + t.id() + "   Type: " + t.type() + "   Points: " + t.points()
                + "   Time: " + t.timeLimitSeconds() + " s");
        lines.add("  " + instruction + (instruction.endsWith("?") || instruction.endsWith("no") ? "" : ":"));
        lines.add("      " + t.content());
        lines.add("  Answer: type it and press Enter"
                + (core.openTasks().size() > 1 ? "  (or  #" + at.number + " <answer>)" : ""));
        lines.add("=====================================================");
        Log.block(lines);
    }

    @Override
    public void taskClosed(ActiveTask task, String answer, boolean timedOut) {
        // SolverCore already logs this.
    }

    @Override
    public void resultReceived(Message m) {
        String status = m.getString("status");
        String taskId = m.getString("taskId");
        int points = m.getInt("pointsAwarded", 0);
        int total = m.getInt("totalScore", 0);
        String correct = m.getString("correctAnswer");
        switch (status == null ? "" : status) {
            case "CORRECT" -> Log.info("RESULT " + taskId + ": CORRECT! +" + points + " points. Your total: " + total);
            case "WRONG" -> Log.info("RESULT " + taskId + ": WRONG. You said \"" + m.getString("givenAnswer")
                    + "\", correct answer: \"" + correct + "\". Your total: " + total);
            case "TIMEOUT" -> Log.info("RESULT " + taskId + ": TIMEOUT - no points. Correct answer: \""
                    + correct + "\". Your total: " + total);
            case "TOO_LATE" -> Log.info("RESULT " + taskId + ": correct, but TOO LATE - '" + m.getString("winner")
                    + "' answered first, no points. Your total: " + total);
            default -> Log.warn("RESULT " + taskId + ": " + status);
        }
    }

    @Override
    public void scoreboardReceived(Map<String, Integer> board, String source) {
        Log.block(Scoreboards.format(board, "SCOREBOARD (" + source + ")"));
    }

    @Override
    public void errorReceived(String text) {
        // SolverCore already logs this.
    }
}
