package common;

/** The six kinds of tasks, with the instruction shown to the player and default settings. */
public enum TaskType {
    REVERSE_STRING("Reverse the given text", "distributed", 10, 30),
    IS_PRIME("Is this number prime? Answer yes or no", "97", 15, 30),
    SORT_NUMBERS("Sort the numbers in ascending order (separate them with spaces)", "42 7 19 88 3", 20, 45),
    COUNT_WORDS("How many words does this sentence contain?", "the quick brown fox", 10, 30),
    IS_PALINDROME("Is this a palindrome (ignore case, spaces, punctuation)? Answer yes or no", "Never odd or even", 10, 30),
    ARITHMETIC("Calculate the result (integers, / is integer division)", "(12 + 7) * 3", 15, 45);

    private final String instruction;
    private final String example;
    private final int defaultPoints;
    private final int defaultTimeLimit;

    TaskType(String instruction, String example, int defaultPoints, int defaultTimeLimit) {
        this.instruction = instruction;
        this.example = example;
        this.defaultPoints = defaultPoints;
        this.defaultTimeLimit = defaultTimeLimit;
    }

    public String instruction() { return instruction; }
    public String example() { return example; }
    public int defaultPoints() { return defaultPoints; }
    public int defaultTimeLimit() { return defaultTimeLimit; }

    /** Accepts a name ("is_prime", "IS-PRIME") or a 1-based number ("2"). Returns null if unknown. */
    public static TaskType parse(String text) {
        if (text == null || text.isBlank()) return null;
        String t = text.trim();
        try {
            int n = Integer.parseInt(t);
            return (n >= 1 && n <= values().length) ? values()[n - 1] : null;
        } catch (NumberFormatException ignored) {
            // not a number, try the name
        }
        try {
            return valueOf(t.toUpperCase().replace('-', '_').replace(' ', '_'));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
