package common;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Configuration = config.properties (in the current folder) + command-line overrides.
 *
 * Command-line arguments have the form key=value (a leading "--" is allowed), e.g.
 *   java -cp battle.jar solver.SolverMain coordinator.host=192.168.1.10 player=alice
 * Use --config=other.properties to read a different file.
 *
 * Nothing is hardcoded: the Coordinator address always comes from here.
 */
public final class Config {

    private final Properties props = new Properties();

    private Config() { }

    public static Config load(String[] args) {
        Config c = new Config();
        String file = "config.properties";
        for (String a : args) {
            if (a.startsWith("--config=")) file = a.substring("--config=".length());
        }

        Path path = Path.of(file);
        if (Files.isRegularFile(path)) {
            try (Reader r = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                c.props.load(r);
                Log.info("Configuration loaded from " + path.toAbsolutePath());
            } catch (IOException e) {
                Log.warn("Could not read " + path + ": " + e.getMessage());
            }
        } else {
            Log.warn("No " + file + " found in " + Path.of("").toAbsolutePath()
                    + " - using command-line arguments and defaults");
        }

        for (String a : args) {
            String arg = a.startsWith("--") ? a.substring(2) : a;
            int eq = arg.indexOf('=');
            if (eq > 0 && !arg.startsWith("config=")) {
                c.props.setProperty(arg.substring(0, eq).trim(), arg.substring(eq + 1).trim());
            } else if (eq <= 0) {
                Log.warn("Ignoring argument '" + a + "' (expected key=value)");
            }
        }
        return c;
    }

    /** Returns the value, or defaultValue if the key is missing or blank. */
    public String get(String key, String defaultValue) {
        String v = props.getProperty(key);
        return (v == null || v.isBlank()) ? defaultValue : v.trim();
    }

    /** Returns the value or stops with a clear message telling the user what to configure. */
    public String require(String key) {
        String v = get(key, null);
        if (v == null) {
            throw new IllegalStateException("Missing setting '" + key + "'. Add it to config.properties "
                    + "or pass it on the command line as " + key + "=VALUE");
        }
        return v;
    }

    public int getInt(String key, int defaultValue) {
        String v = get(key, null);
        if (v == null) return defaultValue;
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            Log.warn("Setting " + key + "=" + v + " is not a number, using " + defaultValue);
            return defaultValue;
        }
    }

    public boolean getBoolean(String key, boolean defaultValue) {
        String v = get(key, null);
        return v == null ? defaultValue : Boolean.parseBoolean(v);
    }
}
