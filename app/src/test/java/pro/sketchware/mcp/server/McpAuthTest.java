package pro.sketchware.mcp.server;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * JVM tests for token comparison, the loopback/LAN authorization policy and the
 * browser-origin check. No Android classes are involved.
 */
public class McpAuthTest {

    // constantTimeEquals

    @Test
    public void constantTimeEqualsAcceptsIdenticalTokens() {
        assertTrue(McpAuth.constantTimeEquals("secret-token", "secret-token"));
    }

    @Test
    public void constantTimeEqualsRejectsDifferentTokens() {
        assertFalse(McpAuth.constantTimeEquals("secret-token", "secret-tokeX"));
        assertFalse(McpAuth.constantTimeEquals("secret-token", "short"));
        assertFalse(McpAuth.constantTimeEquals("short", "secret-token"));
    }

    @Test
    public void constantTimeEqualsRejectsNullInputs() {
        assertFalse(McpAuth.constantTimeEquals(null, "secret"));
        assertFalse(McpAuth.constantTimeEquals("secret", null));
        assertFalse(McpAuth.constantTimeEquals(null, null));
    }

    @Test
    public void constantTimeEqualsAcceptsTwoEmptyStrings() {
        // The loop runs zero times, so diff stays 0.
        assertTrue(McpAuth.constantTimeEquals("", ""));
    }

    // isAuthorized

    @Test
    public void loopbackWithoutConfiguredTokenIsAuthorized() {
        assertTrue(McpAuth.isAuthorized("", false, null, null));
        assertTrue(McpAuth.isAuthorized(null, false, null, null));
    }

    @Test
    public void networkExposureWithoutConfiguredTokenIsRejected() {
        assertFalse(McpAuth.isAuthorized("", true, null, null));
        assertFalse(McpAuth.isAuthorized(null, true, "anything", "anything"));
    }

    @Test
    public void correctHeaderTokenIsAuthorized() {
        assertTrue(McpAuth.isAuthorized("abc123", false, "abc123", null));
        assertTrue(McpAuth.isAuthorized("abc123", true, "abc123", null));
    }

    @Test
    public void wrongOrEmptyHeaderTokenIsRejected() {
        assertFalse(McpAuth.isAuthorized("abc123", false, "wrong", null));
        assertFalse(McpAuth.isAuthorized("abc123", false, "", null));
        assertFalse(McpAuth.isAuthorized("abc123", true, null, null));
    }

    @Test
    public void queryTokenIsOnlyAFallbackWhenNoHeaderTokenIsPresent() {
        assertTrue(McpAuth.isAuthorized("abc123", false, null, "abc123"));
        assertFalse(McpAuth.isAuthorized("abc123", false, "wrong", "abc123"));
        assertFalse(McpAuth.isAuthorized("abc123", false, null, "wrong"));
    }

    // isOriginAllowed

    @Test
    public void missingOriginIsAllowed() {
        assertTrue(McpAuth.isOriginAllowed(null));
        assertTrue(McpAuth.isOriginAllowed(""));
    }

    @Test
    public void loopbackOriginsAreAllowed() {
        assertTrue(McpAuth.isOriginAllowed("http://127.0.0.1:8765"));
        assertTrue(McpAuth.isOriginAllowed("http://localhost:3000"));
        assertTrue(McpAuth.isOriginAllowed("https://127.0.0.1"));
        assertTrue(McpAuth.isOriginAllowed("https://localhost"));
        // The check lowercases before comparing.
        assertTrue(McpAuth.isOriginAllowed("HTTP://LOCALHOST:8765"));
    }

    @Test
    public void remoteOriginsAreRejected() {
        assertFalse(McpAuth.isOriginAllowed("http://evil.example"));
        assertFalse(McpAuth.isOriginAllowed("https://sketchware.pro"));
        assertFalse(McpAuth.isOriginAllowed("http://192.168.1.10:8765"));
    }
}
