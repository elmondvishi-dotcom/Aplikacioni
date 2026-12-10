package common;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Consumer;

/**
 * Console logger. Every line looks like:  [14:03:22.417] [COORDINATOR] message
 * All output goes through one lock so lines from different threads never mix.
 */
public final class Log {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");
    private static final Object LOCK = new Object();
    private static volatile String service = "APP";
    private static volatile Consumer<String> listener;

    private Log() { }

    /** Sets the service name shown in every log line. Call first in main(). */
    public static void init(String serviceName) {
        service = serviceName;
    }

    public static void info(String message) { print("", message); }

    public static void warn(String message) { print("WARN  ", message); }

    public static void error(String message) { print("ERROR ", message); }

    /** Prints several lines without timestamps, as one block (used for console UI). */
    public static void block(List<String> lines) {
        synchronized (LOCK) {
            for (String line : lines) System.out.println(line);
            System.out.flush();
        }
    }

    /** Optional extra receiver of every log line (the Solver GUI shows them in its activity panel). */
    public static void setListener(Consumer<String> newListener) {
        listener = newListener;
    }

    private static void print(String level, String message) {
        String line = "[" + LocalTime.now().format(TIME) + "] [" + service + "] " + level + message;
        synchronized (LOCK) {
            System.out.println(line);
            System.out.flush();
        }
        Consumer<String> l = listener;
        if (l != null) {
            try {
                l.accept(line);
            } catch (RuntimeException ignored) {
                // a broken listener must never break logging
            }
        }
    }
}
