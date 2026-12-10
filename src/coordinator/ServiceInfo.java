package coordinator;

import common.Connection;

import java.util.Map;

/** One entry of the Coordinator's registry: a connected, registered service. */
final class ServiceInfo {

    final String name;
    final String role;
    final String ip;          // IP address seen by the Coordinator (the real remote address)
    final int port;           // remote port of the service's socket
    final Connection connection;
    final Map<String, Object> extra;  // extra REGISTER fields, e.g. rmiPort for the Score Service
    final long registeredAt = System.currentTimeMillis();
    private volatile long lastSeen = System.currentTimeMillis();

    ServiceInfo(String name, String role, String ip, int port, Connection connection, Map<String, Object> extra) {
        this.name = name;
        this.role = role;
        this.ip = ip;
        this.port = port;
        this.connection = connection;
        this.extra = extra;
    }

    /** Called whenever any message (including a HEARTBEAT reply) arrives from this service. */
    void touch() { lastSeen = System.currentTimeMillis(); }

    long millisSinceLastSeen() { return System.currentTimeMillis() - lastSeen; }

    @Override
    public String toString() {
        return name + " (" + role + " @ " + ip + ":" + port + ")";
    }
}
