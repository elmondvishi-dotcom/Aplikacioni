package common;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Converts scoreboards to/from the SCOREBOARD message payload and formats them for the console. */
public final class Scoreboards {

    private Scoreboards() { }

    /** Scoreboard as a JSON-friendly list: [{"player":"alice","score":45}, ...] (keeps the ranking order). */
    public static List<Map<String, Object>> toPayload(Map<String, Integer> board) {
        List<Map<String, Object>> list = new ArrayList<>();
        board.forEach((player, score) -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("player", player);
            row.put("score", score);
            list.add(row);
        });
        return list;
    }

    /** Reads the "scores" list of a SCOREBOARD response. Returns null if the message has none. */
    public static Map<String, Integer> fromPayload(Message m) {
        Object scores = m.getPayload().get("scores");
        if (!(scores instanceof List<?> list)) return null;
        Map<String, Integer> board = new LinkedHashMap<>();
        for (Object o : list) {
            if (o instanceof Map<?, ?> row && row.get("player") != null) {
                Object s = row.get("score");
                board.put(String.valueOf(row.get("player")), s instanceof Number n ? n.intValue() : 0);
            }
        }
        return board;
    }

    public static List<String> format(Map<String, Integer> board, String title) {
        List<String> lines = new ArrayList<>();
        lines.add("+------+----------------------+--------+");
        lines.add(String.format("| %-36s |", title));
        lines.add("+------+----------------------+--------+");
        lines.add("| Rank | Player               | Points |");
        lines.add("+------+----------------------+--------+");
        if (board.isEmpty()) {
            lines.add(String.format("| %-36s |", "(no players yet)"));
        }
        int rank = 1;
        for (Map.Entry<String, Integer> e : board.entrySet()) {
            lines.add(String.format("| %4d | %-20s | %6d |", rank++, e.getKey(), e.getValue()));
        }
        lines.add("+------+----------------------+--------+");
        return lines;
    }
}
