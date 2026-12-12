package pro.sketchware.mcp.server;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

/**
 * Small in-memory log buffer used by the MCP settings screen. Deliberately
 * avoids Android logging so it can also be used from JVM unit tests.
 */
public final class McpLog {

    public static final int MAX_ENTRIES = 400;

    public static final class Entry {
        public final long timestamp;
        public final String level;
        public final String message;

        Entry(long timestamp, String level, String message) {
            this.timestamp = timestamp;
            this.level = level;
            this.message = message;
        }

        public String format() {
            SimpleDateFormat format = new SimpleDateFormat("HH:mm:ss", Locale.US);
            return format.format(new Date(timestamp)) + " " + level + " " + message;
        }
    }

    private static final Deque<Entry> entries = new ArrayDeque<>();

    public static synchronized void add(String level, String message) {
        entries.addLast(new Entry(System.currentTimeMillis(), level == null ? "INFO" : level,
                message == null ? "" : message));
        while (entries.size() > MAX_ENTRIES) {
            entries.removeFirst();
        }
    }

    public static synchronized List<Entry> snapshot() {
        return new ArrayList<>(entries);
    }

    public static synchronized String tail(int maxLines) {
        List<Entry> all = new ArrayList<>(entries);
        int from = Math.max(0, all.size() - Math.max(1, maxLines));
        StringBuilder builder = new StringBuilder();
        for (int i = from; i < all.size(); i++) {
            builder.append(all.get(i).format()).append('\n');
        }
        return builder.toString();
    }

    public static synchronized void clear() {
        entries.clear();
    }

    private McpLog() {
    }
}
