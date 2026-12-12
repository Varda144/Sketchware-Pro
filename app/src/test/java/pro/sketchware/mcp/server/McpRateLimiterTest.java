package pro.sketchware.mcp.server;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * JVM tests for the fixed-window rate limiter.
 *
 * <p>The limiter reads {@link System#currentTimeMillis()} directly (no
 * injectable clock), so real-time window expiry is not tested here: sleeping
 * would make the suite slow and flaky. Window rollover is exercised
 * deterministically with a zero-length window, and the remaining time-based
 * gap is documented in the MCP docs.</p>
 */
public class McpRateLimiterTest {

    private static final long ONE_MINUTE = 60_000L;

    @Test
    public void callsUnderTheLimitAreAllowed() {
        McpRateLimiter limiter = new McpRateLimiter();

        assertTrue(limiter.allow("client", 3, ONE_MINUTE));
        assertTrue(limiter.allow("client", 3, ONE_MINUTE));
        assertTrue(limiter.allow("client", 3, ONE_MINUTE));
    }

    @Test
    public void callsAtTheLimitAreRejected() {
        McpRateLimiter limiter = new McpRateLimiter();

        assertTrue(limiter.allow("client", 2, ONE_MINUTE));
        assertTrue(limiter.allow("client", 2, ONE_MINUTE));
        assertFalse(limiter.allow("client", 2, ONE_MINUTE));
        assertFalse(limiter.allow("client", 2, ONE_MINUTE));
    }

    @Test
    public void limitsAreTrackedPerKey() {
        McpRateLimiter limiter = new McpRateLimiter();

        assertTrue(limiter.allow("phone", 1, ONE_MINUTE));
        assertFalse(limiter.allow("phone", 1, ONE_MINUTE));
        // A different client has its own window.
        assertTrue(limiter.allow("laptop", 1, ONE_MINUTE));
    }

    @Test
    public void anElapsedWindowResetsTheCounter() {
        McpRateLimiter limiter = new McpRateLimiter();

        // A zero-length window is always elapsed, so every call starts a fresh
        // window; this covers the "now - windowStart >= windowMillis" branch
        // without sleeping.
        assertTrue(limiter.allow("client", 1, 0));
        assertTrue(limiter.allow("client", 1, 0));
        assertTrue(limiter.allow("client", 1, 0));
    }

    @Test
    public void resetClearsAllWindows() {
        McpRateLimiter limiter = new McpRateLimiter();

        assertTrue(limiter.allow("client", 1, ONE_MINUTE));
        assertFalse(limiter.allow("client", 1, ONE_MINUTE));

        limiter.reset();

        assertTrue(limiter.allow("client", 1, ONE_MINUTE));
    }
}
