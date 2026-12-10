package coordinator;

import common.Connection;
import common.Log;
import common.Message;
import common.MessageType;
import common.ServiceNames;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * The Coordinator/Gateway: accepts connections, keeps the registry,
 * routes messages and runs the heartbeat.
 *
 * Threads:
 *  - "accept" thread: waits for new sockets (ServerSocket.accept)
 *  - pool "client-N": one ClientHandler per connected service (ExecutorService)
 *  - "heartbeat": every 5 s sends HEARTBEAT and removes silent services
 */
final class CoordinatorServer {

    static final int HEARTBEAT_INTERVAL_SECONDS = 5;
    /** A service that has not answered for 3 heartbeats (15 s) is considered disconnected. */
    static final long HEARTBEAT_TIMEOUT_MS = 15_000;
    private static final Pattern VALID_NAME = Pattern.compile("[A-Za-z0-9_.-]{1,40}");

    private final ServiceRegistry registry = new ServiceRegistry();
    private final ExecutorService clientPool;
    private final ScheduledExecutorService heartbeatExecutor;
    private final String bindAddress;
    private final int port;
    private final boolean logHeartbeats;
    private volatile ServerSocket serverSocket;
    private volatile boolean running = true;

    CoordinatorServer(String bindAddress, int port, int maxClients, boolean logHeartbeats) {
        this.bindAddress = bindAddress;
        this.port = port;
        this.logHeartbeats = logHeartbeats;
        AtomicInteger counter = new AtomicInteger();
        this.clientPool = Executors.newFixedThreadPool(maxClients, r -> {
            Thread t = new Thread(r, "client-" + counter.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        this.heartbeatExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "heartbeat");
            t.setDaemon(true);
            return t;
        });
    }

    /** Opens the server port. Throws IOException if the port is already in use. */
    void bind() throws IOException {
        ServerSocket ss = new ServerSocket();
        ss.setReuseAddress(true);
        // No bind address = listen on ALL network interfaces (needed for other laptops).
        ss.bind(bindAddress == null ? new InetSocketAddress(port) : new InetSocketAddress(bindAddress, port));
        serverSocket = ss;
        Log.info("Coordinator listening on " + (bindAddress == null ? "all interfaces" : bindAddress) + ", port " + port);
        heartbeatExecutor.scheduleAtFixedRate(this::heartbeatTick,
                HEARTBEAT_INTERVAL_SECONDS, HEARTBEAT_INTERVAL_SECONDS, TimeUnit.SECONDS);
        Log.info("Heartbeat every " + HEARTBEAT_INTERVAL_SECONDS + " s, timeout " + HEARTBEAT_TIMEOUT_MS / 1000 + " s");
    }

    /** Accept loop: one new ClientHandler task per incoming connection. */
    void acceptLoop() {
        while (running) {
            try {
                Socket socket = serverSocket.accept();
                try {
                    clientPool.execute(new ClientHandler(this, socket));
                } catch (RejectedExecutionException e) {
                    Log.warn("Rejected connection from " + socket.getInetAddress() + " (server shutting down)");
                    socket.close();
                }
            } catch (IOException e) {
                if (running) Log.warn("Error while accepting a connection: " + e.getMessage());
            }
        }
    }

    void shutdown() {
        running = false;
        heartbeatExecutor.shutdownNow();
        for (ServiceInfo s : registry.all()) s.connection.close();
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (IOException ignored) {
            // shutting down anyway
        }
        clientPool.shutdownNow();
    }

    // ------------------------------------------------------------------ registration

    /** Handles REGISTER. Returns the new registry entry, or null if the registration was rejected. */
    ServiceInfo register(Message msg, Connection conn) {
        String name = msg.getString("name") != null ? msg.getString("name") : msg.getFrom();
        String role = msg.getString("role") != null ? msg.getString("role") : name;
        String remote = conn.remoteIp() + ":" + conn.remotePort();

        if (name == null || !VALID_NAME.matcher(name).matches() || name.equalsIgnoreCase(ServiceNames.COORDINATOR)) {
            Log.warn("Rejected REGISTER from " + remote + ": invalid name '" + name + "'");
            sendError(conn, remote, "Invalid service name '" + name + "' (use letters, digits, _ . -)", msg);
            return null;
        }
        if (!VALID_NAME.matcher(role).matches()) {
            sendError(conn, name, "Invalid role '" + role + "'", msg);
            return null;
        }

        Map<String, Object> extra = new LinkedHashMap<>(msg.getPayload());
        extra.keySet().removeAll(List.of("name", "role", "ip", "port"));
        ServiceInfo info = new ServiceInfo(name, role, conn.remoteIp(), conn.remotePort(), conn, extra);

        ServiceInfo previous = registry.register(info);
        if (previous != null) {
            // Same name again: usually the service restarted/reconnected. Drop the old socket.
            Log.warn("Service '" + name + "' registered again from " + remote + " - replacing old connection " + previous.ip + ":" + previous.port);
            previous.connection.close();
        }

        Log.info("REGISTER " + info + (extra.isEmpty() ? "" : " " + extra)
                + "  reported IP " + msg.getString("ip") + " | online: " + registry.size());

        Message ack = Message.of(MessageType.REGISTER, ServiceNames.COORDINATOR, name)
                .with("status", "OK")
                .with("services", registry.names());
        conn.send(ack);
        printRegistry();
        return info;
    }

    /** Removes a service (only if this exact entry is still registered) and logs it. */
    void unregister(ServiceInfo service, String reason) {
        if (registry.remove(service)) {
            Log.warn("UNREGISTERED " + service + " - reason: " + reason + " | online: " + registry.names());
        }
        service.connection.close();
    }

    // ------------------------------------------------------------------ routing

    /** Forwards a message to its target service(s), or answers with ERROR. */
    void route(ServiceInfo sender, Message msg, MessageType type) {
        String to = msg.getTo();
        if (to == null || to.isBlank()) {
            Log.warn("Invalid " + type + " from " + sender.name + ": missing 'to' field");
            sendError(sender.connection, sender.name, type + " message has no 'to' field", msg);
            return;
        }
        if (to.equalsIgnoreCase(ServiceNames.COORDINATOR)) {
            sendError(sender.connection, sender.name, "The Coordinator does not accept " + type + " messages", msg);
            return;
        }

        List<ServiceInfo> targets = new ArrayList<>(registry.findTargets(to));
        targets.remove(sender); // never echo a message back to its sender
        if (targets.isEmpty()) {
            Log.warn("Cannot route " + type + describe(msg) + " from " + sender.name + ": target '" + to + "' is not online");
            sendError(sender.connection, sender.name, "Target service '" + to + "' is not available", msg);
            return;
        }

        // Overwrite "from" with the registered name so nobody can pretend to be another service.
        Message forward = msg.withFrom(sender.name);
        List<String> delivered = new ArrayList<>();
        for (ServiceInfo target : targets) {
            if (target.connection.send(forward)) {
                delivered.add(target.name);
            } else {
                Log.warn("Delivery to " + target.name + " failed - removing it");
                unregister(target, "send failed");
            }
        }
        if (delivered.isEmpty()) {
            sendError(sender.connection, sender.name, "Target service '" + to + "' is not reachable", msg);
        } else {
            Log.info("ROUTE " + type + describe(msg) + "  " + sender.name + " -> " + String.join(", ", delivered));
        }
    }

    /** Sends an ERROR message. "original" (may be null) is the message that caused it. */
    void sendError(Connection conn, String recipient, String reason, Message original) {
        Message error = Message.of(MessageType.ERROR, ServiceNames.COORDINATOR, recipient).with("reason", reason);
        if (original != null) {
            error.with("originalType", original.getType());
            error.with("originalTo", original.getTo());
            if (original.getString("taskId") != null) error.with("taskId", original.getString("taskId"));
        }
        conn.send(error);
    }

    private static String describe(Message msg) {
        String taskId = msg.getString("taskId");
        return taskId == null ? "" : " [task " + taskId + "]";
    }

    // ------------------------------------------------------------------ heartbeat

    /** Runs every 5 s on the heartbeat thread. Must never throw (that would stop the schedule). */
    private void heartbeatTick() {
        try {
            int alive = 0;
            for (ServiceInfo s : registry.all()) {
                long silentFor = s.millisSinceLastSeen();
                if (silentFor > HEARTBEAT_TIMEOUT_MS) {
                    Log.warn("HEARTBEAT missed: " + s.name + " silent for " + silentFor / 1000 + " s");
                    unregister(s, "heartbeat timeout");
                    continue;
                }
                Message hb = Message.of(MessageType.HEARTBEAT, ServiceNames.COORDINATOR, s.name)
                        .with("time", System.currentTimeMillis());
                if (s.connection.send(hb)) {
                    alive++;
                } else {
                    unregister(s, "heartbeat could not be sent");
                }
            }
            if (logHeartbeats) Log.info("HEARTBEAT sent to " + alive + " service(s)");
        } catch (RuntimeException e) {
            Log.error("Heartbeat error: " + e);
        }
    }

    // ------------------------------------------------------------------ console

    void printRegistry() {
        List<String> lines = new ArrayList<>();
        lines.add("  ---- Service registry: " + registry.size() + " online ----");
        for (ServiceInfo s : registry.all()) {
            lines.add(String.format("  %-18s role=%-14s %-21s last seen %2d s ago",
                    s.name, s.role, s.ip + ":" + s.port, s.millisSinceLastSeen() / 1000));
        }
        if (registry.size() == 0) lines.add("  (empty)");
        Log.block(lines);
    }
}
