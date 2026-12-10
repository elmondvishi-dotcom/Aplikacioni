package score;

import common.Config;
import common.CoordinatorClient;
import common.Log;
import common.Message;
import common.MessageType;
import common.NetUtil;
import common.Scoreboards;
import common.ServiceNames;
import common.SubmitResult;
import common.TaskType;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Path;
import java.rmi.NoSuchObjectException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.List;
import java.util.Map;

/**
 * Score Service: RMI server (registry on port 1099) + socket link to the Coordinator.
 *
 *  - RMI:    remote clients call submitAnswer / getScoreboard / getPlayerScore
 *  - socket: receives answer keys (TASK) and ANSWER messages routed by the Coordinator,
 *            replies with RESULT, and answers SCOREBOARD requests
 *
 *   java -cp battle.jar score.ScoreServiceMain coordinator.host=192.168.1.10 rmi.hostname=192.168.1.12
 */
public final class ScoreServiceMain {

    // Static references keep the remote object and registry from being garbage collected.
    private static ScoreServiceImpl service;
    private static Registry registry;
    private static CoordinatorClient client;

    private ScoreServiceMain() { }

    public static void main(String[] args) {
        Log.init("SCORE");
        Config cfg = Config.load(args);
        String coordinatorHost = cfg.get("coordinator.host", null);
        int coordinatorPort = cfg.getInt("coordinator.port", 5000);
        int rmiPort = cfg.getInt("score.rmiPort", 1099);
        int objectPort = cfg.getInt("score.objectPort", 1100);

        // IMPORTANT for RMI across laptops: the stub that clients download contains this
        // hostname. If it were 127.0.0.1, other laptops would try to connect to themselves.
        String hostname = cfg.get("rmi.hostname", null);
        if (hostname == null) {
            hostname = coordinatorHost != null
                    ? NetUtil.localIpToward(coordinatorHost, coordinatorPort)
                    : NetUtil.detectLocalIp();
            Log.info("rmi.hostname not set - detected this laptop's IP: " + hostname);
        }
        System.setProperty("java.rmi.server.hostname", hostname); // must be set BEFORE exporting

        try {
            service = new ScoreServiceImpl(objectPort, Path.of(cfg.get("score.file", "scoreboard.txt")));
            registry = LocateRegistry.createRegistry(rmiPort);
            registry.rebind(ServiceNames.RMI_BINDING, service);
        } catch (RemoteException e) {
            Log.error("Could not start RMI on ports " + rmiPort + "/" + objectPort + ": " + e.getMessage()
                    + " (is another Score Service running?)");
            System.exit(1);
        }
        Log.info("RMI registry on port " + rmiPort + ", remote object on port " + objectPort);
        Log.info("ScoreService bound at rmi://" + hostname + ":" + rmiPort + "/" + ServiceNames.RMI_BINDING);

        if (coordinatorHost == null) {
            Log.warn("coordinator.host is not set - running in RMI-only mode (no tasks will arrive)");
        } else {
            client = new CoordinatorClient(coordinatorHost, coordinatorPort,
                    ServiceNames.SCORE_SERVICE, ServiceNames.SCORE_SERVICE,
                    Map.of("rmiHost", hostname, "rmiPort", rmiPort), ScoreServiceMain::onMessage);
            client.start();
        }
        console();
    }

    // ------------------------------------------------------------------ socket messages

    private static void onMessage(Message m) {
        MessageType type = m.messageType();
        if (type == null) return;
        switch (type) {
            case TASK -> storeAnswerKey(m);
            case ANSWER -> handleAnswer(m);
            case SCOREBOARD -> sendScoreboard(m.getFrom());
            case ERROR -> Log.warn("ERROR from " + m.getFrom() + ": " + m.getString("reason")
                    + (m.getString("taskId") != null ? " (task " + m.getString("taskId") + ")" : ""));
            default -> Log.warn("Ignoring unexpected " + m.getType() + " from " + m.getFrom());
        }
    }

    private static void storeAnswerKey(Message m) {
        String taskId = m.getString("taskId");
        TaskType type = TaskType.parse(m.getString("taskType"));
        String correct = m.getString("correctAnswer");
        int points = m.getInt("points", 0);
        if (taskId == null || type == null || correct == null || points <= 0) {
            Log.warn("Invalid answer key from " + m.getFrom() + ": " + m.getPayload());
            client.send(Message.of(MessageType.ERROR, ServiceNames.SCORE_SERVICE, m.getFrom())
                    .with("reason", "Invalid answer key: taskId, taskType, correctAnswer and points are required")
                    .with("taskId", taskId));
            return;
        }
        service.registerTask(taskId, type, correct, points);
    }

    private static void handleAnswer(Message m) {
        String taskId = m.getString("taskId");
        String player = m.getString("player") != null ? m.getString("player") : m.getFrom();
        String answer = m.getString("answer");
        Log.info("ANSWER from " + m.getFrom() + " for task " + taskId + ": \"" + answer + "\"");

        SubmitResult result = service.submitAnswer(taskId, player, answer);

        // Result to the player who answered, and a copy to the Task Service.
        client.send(Message.of(MessageType.RESULT, ServiceNames.SCORE_SERVICE, m.getFrom()).withAll(result.toPayload()));
        client.send(Message.of(MessageType.RESULT, ServiceNames.SCORE_SERVICE, ServiceNames.TASK_SERVICE).withAll(result.toPayload()));
    }

    private static void sendScoreboard(String to) {
        Log.info("SCOREBOARD requested by " + to);
        client.send(Message.of(MessageType.SCOREBOARD, ServiceNames.SCORE_SERVICE, to)
                .with("scores", Scoreboards.toPayload(service.sortedBoard())));
    }

    // ------------------------------------------------------------------ console

    private static void console() {
        Log.info("Type 'board' to show the scoreboard, 'quit' to stop.");
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
        try {
            String line;
            while ((line = in.readLine()) != null) {
                switch (line.trim().toLowerCase()) {
                    case "" -> { }
                    case "board" -> Log.block(Scoreboards.format(service.sortedBoard(), "SCOREBOARD (local)"));
                    case "status" -> Log.info("Connected to Coordinator: " + (client != null && client.isConnected()));
                    case "help" -> Log.block(List.of("  board   show scoreboard", "  status  connection status", "  quit    stop"));
                    case "quit", "exit" -> shutdown();
                    default -> Log.info("Unknown command (try 'help')");
                }
            }
        } catch (IOException e) {
            Log.warn("Console closed: " + e.getMessage());
        }
        // stdin closed: the RMI threads keep the service alive.
    }

    private static void shutdown() {
        Log.info("Stopping Score Service");
        if (client != null) client.stop();
        try {
            registry.unbind(ServiceNames.RMI_BINDING);
            UnicastRemoteObject.unexportObject(service, true);
            UnicastRemoteObject.unexportObject(registry, true);
        } catch (RemoteException | java.rmi.NotBoundException e) {
            if (!(e instanceof NoSuchObjectException)) Log.warn("RMI shutdown: " + e.getMessage());
        }
        System.exit(0);
    }
}
