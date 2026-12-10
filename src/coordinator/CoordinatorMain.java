package coordinator;

import common.Config;
import common.Log;
import common.NetUtil;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.List;

/**
 * Entry point of the Coordinator/Gateway Service (default port 5000).
 *
 *   java -cp battle.jar coordinator.CoordinatorMain [coordinator.port=5000]
 */
public final class CoordinatorMain {

    private CoordinatorMain() { }

    public static void main(String[] args) {
        Log.init("COORDINATOR");
        Config cfg = Config.load(args);
        int port = cfg.getInt("coordinator.port", 5000);

        CoordinatorServer server = new CoordinatorServer(
                cfg.get("coordinator.bind", null),          // empty = all network interfaces
                port,
                cfg.getInt("coordinator.maxClients", 32),   // size of the client thread pool
                cfg.getBoolean("coordinator.logHeartbeats", false));
        try {
            server.bind();
        } catch (IOException e) {
            Log.error("Cannot open port " + port + ": " + e.getMessage() + " (is another Coordinator running?)");
            System.exit(1);
        }

        List<String> ips = NetUtil.listLocalIps();
        Log.info("IP addresses of this laptop: " + ips);
        Log.info("On the other laptops set coordinator.host to the Wi-Fi/LAN address above, coordinator.port=" + port);

        Thread acceptThread = new Thread(server::acceptLoop, "accept");
        acceptThread.start();

        Runtime.getRuntime().addShutdownHook(new Thread(server::shutdown));
        console(server);
    }

    /** Small console: list / help / quit. */
    private static void console(CoordinatorServer server) {
        Log.info("Type 'list' to show the registry, 'help' for commands.");
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
        try {
            String line;
            while ((line = in.readLine()) != null) {
                switch (line.trim().toLowerCase()) {
                    case "" -> { }
                    case "list", "ls" -> server.printRegistry();
                    case "quit", "exit" -> {
                        Log.info("Shutting down the Coordinator");
                        System.exit(0);
                    }
                    case "help" -> Log.block(List.of("  list  - show registered services", "  quit  - stop the Coordinator"));
                    default -> Log.info("Unknown command '" + line.trim() + "' (try 'help')");
                }
            }
        } catch (IOException e) {
            Log.warn("Console closed: " + e.getMessage());
        }
        // stdin closed (e.g. started in the background): keep running, the accept thread is alive.
    }
}
