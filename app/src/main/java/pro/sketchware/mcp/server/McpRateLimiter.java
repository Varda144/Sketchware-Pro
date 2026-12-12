package pro.sketchware.mcp.server;

import java.util.HashMap;
import java.util.Map;

/**
 * Fixed-window per-client rate limiter. Prevents a runaway agent from pinning a
 * phone CPU with thousands of tool calls per second.
 */
public final class McpRateLimiter {

    private static final class Window {
        long windowStart;
        int count;
    }

    private final Map<String, Window> windows = new HashMap<>();

    public synchronized boolean allow(String key, int limit, long windowMillis) {
        long now = System.currentTimeMillis();
        Window window = windows.get(key);
        if (window == null || now - window.windowStart >= windowMillis) {
            window = new Window();
            window.windowStart = now;
            windows.put(key, window);
        }
        if (window.count >= limit) {
            return false;
        }
        window.count++;
        return true;
    }

    public synchronized void reset() {
        windows.clear();
    }
}
