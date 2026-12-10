package task;

import common.Task;
import common.TaskType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * Creates tasks (random or from user input) and computes their correct answers.
 * Thread-safe: used by the auto-generator thread and the console thread.
 */
final class TaskFactory {

    /** A task together with its correct answer (the answer is only sent to the Score Service). */
    record GeneratedTask(Task task, String correctAnswer) { }

    private static final String[] WORDS = {
        "socket", "network", "thread", "coordinator", "protocol", "distributed",
        "heartbeat", "gateway", "java", "packet", "server", "client", "router", "latency"
    };
    private static final String[] SENTENCES = {
        "Distributed systems are made of independent services",
        "Every message in this project is a single JSON line",
        "The coordinator routes tasks between services",
        "Threads allow the solver to handle many tasks at once",
        "Remote method invocation lets Java objects talk across machines",
        "A heartbeat detects clients that silently disconnected",
        "Sockets connect two programs over the network"
    };
    private static final String[] PALINDROMES = {
        "racecar", "level", "Never odd or even", "Was it a car or a cat I saw", "noon", "Step on no pets", "stats"
    };
    private static final String[] NOT_PALINDROMES = {
        "socket", "network", "Java threads", "server", "Hello world", "gateway"
    };

    private final AtomicInteger counter = new AtomicInteger();
    /** Prefix based on the start time, so task ids stay unique when the service restarts. */
    private final String idPrefix = "T" + Long.toString(System.currentTimeMillis() % 1_000_000, 36).toUpperCase(Locale.ROOT);

    private String nextId() {
        return idPrefix + "-" + counter.incrementAndGet();
    }

    GeneratedTask random() {
        TaskType[] types = TaskType.values();
        return random(types[ThreadLocalRandom.current().nextInt(types.length)]);
    }

    GeneratedTask random(TaskType type) {
        return create(type, randomContent(type), type.defaultPoints(), type.defaultTimeLimit());
    }

    /** Creates a task from user input. @throws IllegalArgumentException if the content is invalid for the type */
    GeneratedTask create(TaskType type, String content, int points, int timeLimitSeconds) {
        String clean = content == null ? "" : content.trim();
        String answer = computeAnswer(type, clean);
        return new GeneratedTask(new Task(nextId(), type, clean, points, timeLimitSeconds), answer);
    }

    // ------------------------------------------------------------------ random content

    private static String randomContent(TaskType type) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        return switch (type) {
            case REVERSE_STRING -> WORDS[r.nextInt(WORDS.length)];
            case IS_PRIME -> {
                long n = r.nextLong(10, 1000);
                if (r.nextBoolean()) { // about half of the questions have the answer "yes"
                    while (!isPrime(n)) n++;
                }
                yield String.valueOf(n);
            }
            case SORT_NUMBERS -> {
                int count = r.nextInt(5, 8);
                List<String> nums = new ArrayList<>();
                for (int i = 0; i < count; i++) nums.add(String.valueOf(r.nextInt(1, 100)));
                yield String.join(" ", nums);
            }
            case COUNT_WORDS -> SENTENCES[r.nextInt(SENTENCES.length)];
            case IS_PALINDROME -> r.nextBoolean()
                    ? PALINDROMES[r.nextInt(PALINDROMES.length)]
                    : NOT_PALINDROMES[r.nextInt(NOT_PALINDROMES.length)];
            case ARITHMETIC -> {
                int a = r.nextInt(2, 31), b = r.nextInt(2, 31), c = r.nextInt(2, 13), d = r.nextInt(1, 50);
                yield switch (r.nextInt(4)) {
                    case 0 -> a + " + " + b + " * " + c;
                    case 1 -> "(" + a + " + " + b + ") * " + c;
                    case 2 -> a + " * " + c + " - " + d;
                    default -> "(" + a + " - " + b + ") * " + c + " + " + d;
                };
            }
        };
    }

    // ------------------------------------------------------------------ correct answers

    /** Computes the correct answer. @throws IllegalArgumentException if the content does not fit the type */
    static String computeAnswer(TaskType type, String content) {
        if (content == null || content.isBlank()) throw new IllegalArgumentException("content must not be empty");
        String c = content.trim();
        return switch (type) {
            case REVERSE_STRING -> new StringBuilder(c).reverse().toString();
            case IS_PRIME -> {
                long n;
                try {
                    n = Long.parseLong(c);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("IS_PRIME needs a whole number, got '" + c + "'");
                }
                if (n > 1_000_000_000_000L) throw new IllegalArgumentException("number too large (max 10^12)");
                yield isPrime(n) ? "yes" : "no";
            }
            case SORT_NUMBERS -> {
                List<Long> nums = new ArrayList<>();
                try {
                    for (String part : c.split("[,;\\s]+")) {
                        if (!part.isEmpty()) nums.add(Long.parseLong(part));
                    }
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("SORT_NUMBERS needs numbers separated by spaces or commas");
                }
                if (nums.size() < 2) throw new IllegalArgumentException("SORT_NUMBERS needs at least 2 numbers");
                Collections.sort(nums);
                yield nums.stream().map(String::valueOf).collect(Collectors.joining(" "));
            }
            case COUNT_WORDS -> String.valueOf(c.split("\\s+").length);
            case IS_PALINDROME -> {
                String letters = c.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
                if (letters.isEmpty()) throw new IllegalArgumentException("IS_PALINDROME needs letters or digits");
                yield new StringBuilder(letters).reverse().toString().equals(letters) ? "yes" : "no";
            }
            case ARITHMETIC -> String.valueOf(ExpressionEvaluator.evaluate(c));
        };
    }

    static boolean isPrime(long n) {
        if (n < 2) return false;
        if (n % 2 == 0) return n == 2;
        for (long i = 3; i * i <= n; i += 2) {
            if (n % i == 0) return false;
        }
        return true;
    }
}
