package score;

import common.TaskType;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Compares a player's answer with the correct answer in a forgiving way:
 * case and extra spaces are ignored, "y"/"true" count as "yes", "1,2,3" equals "1 2 3", "007" equals "7".
 */
final class AnswerValidator {

    private AnswerValidator() { }

    static boolean isCorrect(TaskType type, String expected, String given) {
        if (expected == null || given == null) return false;
        String g = given.trim();
        String e = expected.trim();
        return switch (type) {
            case REVERSE_STRING -> g.replaceAll("\\s+", " ").equalsIgnoreCase(e.replaceAll("\\s+", " "));
            case IS_PRIME, IS_PALINDROME -> {
                String a = yesNo(g);
                yield a != null && a.equals(yesNo(e));
            }
            case SORT_NUMBERS -> {
                List<Long> a = numbers(g);
                yield a != null && a.equals(numbers(e));
            }
            case COUNT_WORDS, ARITHMETIC -> {
                Long a = number(g);
                yield a != null && a.equals(number(e));
            }
        };
    }

    private static String yesNo(String s) {
        return switch (s.toLowerCase(Locale.ROOT)) {
            case "yes", "y", "true" -> "yes";
            case "no", "n", "false" -> "no";
            default -> null;
        };
    }

    private static List<Long> numbers(String s) {
        List<Long> list = new ArrayList<>();
        for (String part : s.split("[,;\\s]+")) {
            if (part.isEmpty()) continue;
            Long n = number(part);
            if (n == null) return null;
            list.add(n);
        }
        return list.isEmpty() ? null : list;
    }

    private static Long number(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
