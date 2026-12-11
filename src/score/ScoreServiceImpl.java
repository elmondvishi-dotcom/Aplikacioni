package score;

import common.Log;
import common.ScoreService;
import common.SubmitResult;
import common.SubmitResult.Status;
import common.TaskType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.rmi.RemoteException;
import java.rmi.server.RemoteServer;
import java.rmi.server.ServerNotActiveException;
import java.rmi.server.UnicastRemoteObject;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * RMI implementation of the Score Service.
 *
 * Methods can be called at the same time by RMI threads (remote clients) and by the
 * socket thread (ANSWER messages), so all state lives in ConcurrentHashMaps and the
 * scoreboard file is written under a lock.
 */
public final class ScoreServiceImpl extends UnicastRemoteObject implements ScoreService {

    private static final long serialVersionUID = 1L;

    /** The correct answer for one task, received from the Task Service. */
    private record AnswerKey(TaskType type, String correctAnswer, int points) { }

    private final transient ConcurrentHashMap<String, Integer> scores = new ConcurrentHashMap<>();
    private final transient ConcurrentHashMap<String, AnswerKey> answerKeys = new ConcurrentHashMap<>();
    /** taskId -> players who already answered it (each player may answer a task once). */
    private final transient ConcurrentHashMap<String, Set<String>> answeredBy = new ConcurrentHashMap<>();
    /** taskId -> the player who answered it correctly first. Only that player gets the points. */
    private final transient ConcurrentHashMap<String, String> winners = new ConcurrentHashMap<>();
    private final transient Path scoreFile;

    /**
     * @param objectPort fixed TCP port for the remote object, so it can be opened in the firewall
     *                   (without it RMI would pick a random port)
     */
    public ScoreServiceImpl(int objectPort, Path scoreFile) throws RemoteException {
        super(objectPort);
        this.scoreFile = scoreFile.toAbsolutePath();
        loadScores();
    }

    /** Stores the correct answer of a task (called when a TASK message arrives). Not remote. */
    public void registerTask(String taskId, TaskType type, String correctAnswer, int points) {
        answerKeys.put(taskId, new AnswerKey(type, correctAnswer, points));
        Log.info("Answer key stored for task " + taskId + " [" + type + "] = \"" + correctAnswer + "\" (" + points + " pts)");
    }

    // ------------------------------------------------------------------ remote methods

    @Override
    public SubmitResult submitAnswer(String taskId, String playerName, String answer) {
        String via = callerDescription();
        if (taskId == null || taskId.isBlank() || playerName == null || playerName.isBlank()) {
            Log.warn("INVALID submission (missing task id or player name)" + via);
            return new SubmitResult(taskId, playerName, Status.INVALID, 0, 0, null, answer);
        }
        String player = playerName.trim();
        String given = answer == null ? "" : answer.trim();

        AnswerKey key = answerKeys.get(taskId);
        if (key == null) {
            Log.warn("UNKNOWN TASK " + taskId + " - answer from '" + player + "' ignored" + via);
            return new SubmitResult(taskId, player, Status.UNKNOWN_TASK, 0, scores.getOrDefault(player, 0), null, given);
        }

        Set<String> players = answeredBy.computeIfAbsent(taskId, k -> ConcurrentHashMap.newKeySet());
        if (!players.add(player.toLowerCase(Locale.ROOT))) {
            Log.warn("DUPLICATE answer for task " + taskId + " from '" + player + "' - ignored" + via);
            return new SubmitResult(taskId, player, Status.ALREADY_ANSWERED, 0,
                    scores.getOrDefault(player, 0), key.correctAnswer(), given);
        }

        scores.putIfAbsent(player, 0); // the player appears on the board even with 0 points
        Status status;
        int awarded = 0;
        if (given.equalsIgnoreCase(common.ServiceNames.TIMEOUT_ANSWER)) {
            status = Status.TIMEOUT;
            Log.info("TIMEOUT  task " + taskId + ": '" + player + "' did not answer in time (0 pts)" + via);
        } else if (AnswerValidator.isCorrect(key.type(), key.correctAnswer(), given)) {
            // putIfAbsent is atomic: if two correct answers arrive at the same moment,
            // exactly one of them becomes the winner of the task.
            String first = winners.putIfAbsent(taskId, player);
            if (first == null) {
                status = Status.CORRECT;
                awarded = key.points();
                scores.merge(player, awarded, Integer::sum); // atomic add
                Log.info("CORRECT  task " + taskId + ": '" + player + "' answered \"" + given
                        + "\" FIRST -> +" + awarded + " pts" + via);
            } else {
                status = Status.TOO_LATE;
                Log.info("TOO LATE task " + taskId + ": '" + player + "' was correct, but '" + first
                        + "' answered first (0 pts)" + via);
            }
        } else {
            status = Status.WRONG;
            Log.info("WRONG    task " + taskId + ": '" + player + "' answered \"" + given
                    + "\", expected \"" + key.correctAnswer() + "\"" + via);
        }
        int total = scores.getOrDefault(player, 0);
        saveScores();
        return new SubmitResult(taskId, player, status, awarded, total, key.correctAnswer(), given,
                winners.get(taskId));
    }

    @Override
    public Map<String, Integer> getScoreboard() {
        Log.info("RMI getScoreboard() called" + callerDescription());
        return sortedBoard();
    }

    @Override
    public int getPlayerScore(String playerName) {
        int score = playerName == null ? 0 : scores.getOrDefault(playerName.trim(), 0);
        Log.info("RMI getPlayerScore(\"" + playerName + "\") = " + score + callerDescription());
        return score;
    }

    // ------------------------------------------------------------------ helpers

    /** Scores sorted by points (desc), then name. LinkedHashMap is Serializable, so RMI can return it. */
    Map<String, Integer> sortedBoard() {
        Map<String, Integer> board = new LinkedHashMap<>();
        scores.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .forEach(e -> board.put(e.getKey(), e.getValue()));
        return board;
    }

    /** " (RMI client 192.168.1.12)" when called remotely, " (via socket)" for local calls. */
    private static String callerDescription() {
        try {
            return " (RMI client " + RemoteServer.getClientHost() + ")";
        } catch (ServerNotActiveException e) {
            return " (via socket)";
        }
    }

    /** Writes the scoreboard to a temp file and then replaces scoreboard.txt (never half-written). */
    private synchronized void saveScores() {
        Map<String, Integer> board = sortedBoard();
        StringBuilder sb = new StringBuilder();
        sb.append("# Distributed Task Battle System - scoreboard\n");
        sb.append("# Last update: ")
          .append(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))).append('\n');
        board.forEach((player, score) -> sb.append(player).append('=').append(score).append('\n'));
        Path tmp = scoreFile.resolveSibling(scoreFile.getFileName() + ".tmp");
        try {
            Files.writeString(tmp, sb, StandardCharsets.UTF_8);
            Files.move(tmp, scoreFile, StandardCopyOption.REPLACE_EXISTING);
            Log.info("Scoreboard saved to " + scoreFile.getFileName() + ": " + board);
        } catch (IOException e) {
            Log.error("Could not save the scoreboard: " + e.getMessage());
        }
    }

    /** Loads previous scores so they survive a restart of the Score Service. */
    private void loadScores() {
        if (!Files.isRegularFile(scoreFile)) {
            Log.info("No previous " + scoreFile.getFileName() + " - starting with an empty scoreboard");
            return;
        }
        try {
            List<String> lines = Files.readAllLines(scoreFile, StandardCharsets.UTF_8);
            for (String line : lines) {
                String l = line.trim();
                int eq = l.lastIndexOf('=');
                if (l.isEmpty() || l.startsWith("#") || eq <= 0) continue;
                try {
                    scores.put(l.substring(0, eq).trim(), Integer.parseInt(l.substring(eq + 1).trim()));
                } catch (NumberFormatException ignored) {
                    Log.warn("Skipping bad line in scoreboard file: " + l);
                }
            }
            Log.info("Loaded " + scores.size() + " player(s) from " + scoreFile);
        } catch (IOException e) {
            Log.warn("Could not read " + scoreFile + ": " + e.getMessage());
        }
    }
}
