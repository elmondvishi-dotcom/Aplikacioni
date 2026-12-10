package common;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Client-side link to the Coordinator, shared by Task, Solver and Score services.
 *
 *  - connects and sends REGISTER
 *  - answers the Coordinator's HEARTBEAT automatically
 *  - hands every other message to the service's handler
 *  - if the Coordinator disappears, it keeps retrying every 3 s (no crash)
 *
 * All network reading happens on one background thread ("coordinator-link").
 */
public final class CoordinatorClient {

    private static final int CONNECT_TIMEOUT_MS = 5_000;
    /** Coordinator sends a heartbeat every 5 s, so 20 s of silence means the link is dead. */
    private static final int READ_TIMEOUT_MS = 20_000;
    private static final int RECONNECT_DELAY_MS = 3_000;

    private final String host;
    private final int port;
    private final String name;
    private final String role;
    private final Map<String, Object> extraInfo;
    private final Consumer<Message> handler;

    private volatile Connection connection;
    private volatile boolean registered;
    private volatile boolean running;
    private Thread networkThread;

    /**
     * @param name      unique name of this service instance (e.g. "Solver-alice")
     * @param role      service type used for routing (e.g. "SolverService")
     * @param extraInfo extra fields put into the REGISTER payload
     * @param handler   called (on the network thread) for every TASK/ANSWER/RESULT/ERROR/SCOREBOARD
     */
    public CoordinatorClient(String host, int port, String name, String role,
                             Map<String, Object> extraInfo, Consumer<Message> handler) {
        this.host = host;
        this.port = port;
        this.name = name;
        this.role = role;
        this.extraInfo = extraInfo == null ? Map.of() : new LinkedHashMap<>(extraInfo);
        this.handler = handler;
    }

    public synchronized void start() {
        if (running) return;
        running = true;
        networkThread = new Thread(this::connectLoop, "coordinator-link");
        networkThread.start();
    }

    public void stop() {
        running = false;
        Connection c = connection;
        if (c != null) c.close();
        if (networkThread != null) networkThread.interrupt();
    }

    public boolean isConnected() { return registered; }

    public String getName() { return name; }

    /** Sends a message through the Coordinator. Returns false (and logs) if not connected. */
    public boolean send(Message message) {
        Connection c = connection;
        if (c == null || !registered) {
            Log.warn("Not connected to the Coordinator - " + message.getType() + " to "
                    + message.getTo() + " was NOT sent");
            return false;
        }
        if (!c.send(message)) {
            Log.warn("Sending " + message.getType() + " failed - the connection is broken");
            c.close(); // the read loop will notice and reconnect
            return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ internals

    private void connectLoop() {
        while (running) {
            Socket socket = new Socket();
            try {
                Log.info("Connecting to Coordinator at " + host + ":" + port + " ...");
                socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
                socket.setSoTimeout(READ_TIMEOUT_MS);
                Connection conn = new Connection(socket);
                connection = conn;
                Log.info("TCP connection established (local address " + conn.localIp() + ":" + conn.localPort() + ")");
                conn.send(buildRegister(conn));
                readLoop(conn);
                if (running) Log.warn("The Coordinator closed the connection");
            } catch (SocketTimeoutException e) {
                if (connection == null) {
                    Log.warn("Connection attempt to " + host + ":" + port + " timed out (wrong IP or firewall?)");
                } else {
                    Log.warn("No heartbeat from the Coordinator for " + READ_TIMEOUT_MS / 1000 + " s - connection lost");
                }
            } catch (IOException e) {
                if (!running) {
                    // stopped on purpose, nothing to report
                } else if (connection != null) {
                    Log.warn("Connection to the Coordinator lost (" + e.getMessage() + ")");
                } else {
                    Log.warn("Coordinator not reachable at " + host + ":" + port + " (" + e.getMessage() + ")");
                }
            } finally {
                registered = false;
                Connection c = connection;
                connection = null;
                if (c != null) {
                    c.close();
                } else {
                    try { socket.close(); } catch (IOException ignored) { /* nothing to do */ }
                }
            }
            if (running) {
                Log.info("Reconnecting in " + RECONNECT_DELAY_MS / 1000 + " s ...");
                try {
                    Thread.sleep(RECONNECT_DELAY_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private Message buildRegister(Connection conn) {
        return Message.of(MessageType.REGISTER, name, ServiceNames.COORDINATOR)
                .with("name", name)
                .with("role", role)
                .with("ip", conn.localIp())
                .with("port", conn.localPort())
                .withAll(extraInfo);
    }

    private void readLoop(Connection conn) throws IOException {
        String line;
        while (running && (line = conn.readLine()) != null) {
            Message msg;
            try {
                msg = Message.fromJson(line);
            } catch (IllegalArgumentException e) {
                Log.warn("Ignoring invalid message from Coordinator: " + e.getMessage());
                continue;
            }
            MessageType type = msg.messageType();
            if (type == MessageType.HEARTBEAT) {
                // Reply so the Coordinator knows we are still alive.
                conn.send(Message.of(MessageType.HEARTBEAT, name, ServiceNames.COORDINATOR));
                continue;
            }
            if (type == MessageType.REGISTER) {
                registered = true;
                Log.info("REGISTERED with Coordinator as '" + name + "'. Online services: "
                        + msg.getPayload().get("services"));
                continue;
            }
            try {
                handler.accept(msg);
            } catch (RuntimeException e) {
                // A bug in a handler must never kill the network thread.
                Log.error("Error while handling " + msg.getType() + " message: " + e);
            }
        }
    }
}
