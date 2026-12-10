package coordinator;

import common.Connection;
import common.Log;
import common.Message;
import common.MessageType;

import java.io.IOException;
import java.net.Socket;
import java.net.SocketTimeoutException;

/**
 * Handles ONE client connection. Each instance runs on its own thread from the
 * Coordinator's thread pool, so a slow or dead client never blocks the others.
 *
 * Life cycle: wait for REGISTER -> then read messages and route them -> on any
 * disconnect/error remove the service from the registry. No exception escapes run().
 */
final class ClientHandler implements Runnable {

    /** Registered clients answer heartbeats every 5 s, so 30 s of silence = dead client. */
    private static final int READ_TIMEOUT_MS = 30_000;

    private final CoordinatorServer server;
    private final Socket socket;

    ClientHandler(CoordinatorServer server, Socket socket) {
        this.server = server;
        this.socket = socket;
    }

    @Override
    public void run() {
        String who = socket.getInetAddress().getHostAddress() + ":" + socket.getPort();
        Connection conn = null;
        ServiceInfo me = null;
        try {
            conn = new Connection(socket);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            Log.info("New connection from " + who + " (handled by thread " + Thread.currentThread().getName() + ")");

            String line;
            while ((line = conn.readLine()) != null) {
                // 1. Parse the JSON line. Invalid JSON -> ERROR back, keep the connection.
                Message msg;
                try {
                    msg = Message.fromJson(line);
                } catch (IllegalArgumentException e) {
                    Log.warn("Invalid message from " + (me != null ? me.name : who) + ": " + e.getMessage());
                    server.sendError(conn, me != null ? me.name : who, "Invalid message: " + e.getMessage(), null);
                    continue;
                }
                MessageType type = msg.messageType();
                if (type == null) {
                    Log.warn("Unknown message type '" + msg.getType() + "' from " + (me != null ? me.name : who));
                    server.sendError(conn, me != null ? me.name : who, "Unknown message type '" + msg.getType() + "'", msg);
                    continue;
                }

                // 2. The first message must be REGISTER.
                if (me == null) {
                    if (type != MessageType.REGISTER) {
                        server.sendError(conn, who, "You must send REGISTER before " + type, msg);
                        continue;
                    }
                    me = server.register(msg, conn);
                    continue;
                }

                // 3. Registered: every message proves the service is alive.
                me.touch();
                switch (type) {
                    case HEARTBEAT -> { /* heartbeat reply: lastSeen already updated */ }
                    case REGISTER -> server.sendError(conn, me.name, "Already registered as '" + me.name + "'", msg);
                    default -> server.route(me, msg, type);
                }
            }
            Log.warn("Connection closed by " + (me != null ? me.name : who));
        } catch (SocketTimeoutException e) {
            Log.warn("No data from " + (me != null ? me.name : who) + " for " + READ_TIMEOUT_MS / 1000 + " s - closing");
        } catch (IOException e) {
            // Typical when a laptop leaves the network or a service is killed: NOT a crash.
            Log.warn("Connection lost with " + (me != null ? me.name : who) + ": " + e.getMessage());
        } catch (RuntimeException e) {
            Log.error("Unexpected error with " + (me != null ? me.name : who) + ": " + e);
        } finally {
            if (conn != null) {
                conn.close();
            } else {
                try { socket.close(); } catch (IOException ignored) { /* nothing to do */ }
            }
            if (me != null) server.unregister(me, "disconnected");
        }
    }
}
