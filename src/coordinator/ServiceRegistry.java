package coordinator;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe registry of online services. Many ClientHandler threads and the
 * heartbeat thread use it at the same time, so it is backed by a ConcurrentHashMap.
 * Keys are lower-case names, so "solver-alice" and "Solver-alice" are the same service.
 */
final class ServiceRegistry {

    private final ConcurrentHashMap<String, ServiceInfo> services = new ConcurrentHashMap<>();

    private static String key(String name) { return name.toLowerCase(Locale.ROOT); }

    /** Adds the service and returns the previous entry with the same name (or null). */
    ServiceInfo register(ServiceInfo info) {
        return services.put(key(info.name), info);
    }

    /**
     * Removes exactly this entry. If the name was meanwhile taken by a newer connection
     * (the service reconnected), nothing is removed and false is returned.
     */
    boolean remove(ServiceInfo info) {
        return services.remove(key(info.name), info);
    }

    /**
     * Finds the recipients of a message:
     *  1. a service whose name equals "to"  (e.g. "Solver-alice"), otherwise
     *  2. every service whose role equals "to" (e.g. "SolverService" -> all solvers).
     */
    List<ServiceInfo> findTargets(String to) {
        ServiceInfo exact = services.get(key(to));
        if (exact != null) return List.of(exact);
        List<ServiceInfo> result = new ArrayList<>();
        for (ServiceInfo s : services.values()) {
            if (s.role.equalsIgnoreCase(to)) result.add(s);
        }
        return result;
    }

    Collection<ServiceInfo> all() {
        List<ServiceInfo> list = new ArrayList<>(services.values());
        list.sort(Comparator.comparing((ServiceInfo s) -> s.role).thenComparing(s -> s.name));
        return list;
    }

    int size() { return services.size(); }

    List<String> names() {
        List<String> names = new ArrayList<>();
        for (ServiceInfo s : all()) names.add(s.name);
        return names;
    }
}
