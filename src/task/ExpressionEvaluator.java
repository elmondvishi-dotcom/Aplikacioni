package task;

/**
 * Evaluates integer arithmetic such as "(12 + 7) * 3 - 10 / 4".
 * Supports + - * / % , parentheses and unary minus (recursive-descent parser).
 *
 *   expression = term   { ('+' | '-') term }
 *   term       = factor { ('*' | '/' | '%') factor }
 *   factor     = ['-' | '+'] factor | number | '(' expression ')'
 */
final class ExpressionEvaluator {

    private final String s;
    private int pos;

    private ExpressionEvaluator(String s) { this.s = s; }

    /** @throws IllegalArgumentException for syntax errors, division by zero or overflow */
    static long evaluate(String expression) {
        ExpressionEvaluator e = new ExpressionEvaluator(expression);
        try {
            long value = e.parseExpression();
            e.skipSpaces();
            if (e.pos < e.s.length()) {
                throw new IllegalArgumentException("unexpected '" + e.s.charAt(e.pos) + "' in expression");
            }
            return value;
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException("result is too large");
        }
    }

    private long parseExpression() {
        long value = parseTerm();
        while (true) {
            if (eat('+')) value = Math.addExact(value, parseTerm());
            else if (eat('-')) value = Math.subtractExact(value, parseTerm());
            else return value;
        }
    }

    private long parseTerm() {
        long value = parseFactor();
        while (true) {
            if (eat('*')) {
                value = Math.multiplyExact(value, parseFactor());
            } else if (eat('/')) {
                long d = parseFactor();
                if (d == 0) throw new IllegalArgumentException("division by zero");
                value /= d;
            } else if (eat('%')) {
                long d = parseFactor();
                if (d == 0) throw new IllegalArgumentException("division by zero");
                value %= d;
            } else {
                return value;
            }
        }
    }

    private long parseFactor() {
        if (eat('-')) return Math.negateExact(parseFactor());
        if (eat('+')) return parseFactor();
        if (eat('(')) {
            long value = parseExpression();
            if (!eat(')')) throw new IllegalArgumentException("missing ')'");
            return value;
        }
        skipSpaces();
        int start = pos;
        while (pos < s.length() && Character.isDigit(s.charAt(pos))) pos++;
        if (start == pos) throw new IllegalArgumentException("expected a number at position " + (pos + 1));
        return Long.parseLong(s.substring(start, pos)); // NumberFormatException is an IllegalArgumentException
    }

    private boolean eat(char c) {
        skipSpaces();
        if (pos < s.length() && s.charAt(pos) == c) {
            pos++;
            return true;
        }
        return false;
    }

    private void skipSpaces() {
        while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) pos++;
    }
}
