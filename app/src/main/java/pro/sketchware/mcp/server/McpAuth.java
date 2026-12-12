package pro.sketchware.mcp.server;

/**
 * Token and network exposure checks. Kept Android-free so it can be unit tested
 * on the JVM.
 *
 * <p>Policy: a token is mandatory whenever the server is bound to a non-loopback
 * interface. A loopback-only server may run without a token (equivalent to
 * {@code localhost} access with no network exposure).</p>
 */
public final class McpAuth {

    public static boolean constantTimeEquals(String expected, String actual) {
        if (expected == null || actual == null) {
            return false;
        }
        byte[] a = expected.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] b = actual.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (a.length != b.length) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < a.length; i++) {
            diff |= a[i] ^ b[i];
        }
        return diff == 0;
    }

    /**
     * @param requiredToken  configured token (may be empty)
     * @param networkExposed true when bound to 0.0.0.0 or another non-loopback address
     * @param headerToken    token supplied by the client via Authorization/X-MCP-Token
     * @param queryToken     token supplied as ?token= (fallback for simple clients)
     */
    public static boolean isAuthorized(String requiredToken, boolean networkExposed,
                                       String headerToken, String queryToken) {
        if (requiredToken == null || requiredToken.isEmpty()) {
            return !networkExposed;
        }
        if (constantTimeEquals(requiredToken, headerToken)) {
            return true;
        }
        return headerToken == null && constantTimeEquals(requiredToken, queryToken);
    }

    /** Rejects cross-site browser requests; native MCP clients send no Origin. */
    public static boolean isOriginAllowed(String origin) {
        if (origin == null || origin.isEmpty()) {
            return true;
        }
        String lower = origin.toLowerCase(java.util.Locale.ROOT);
        return lower.startsWith("http://127.0.0.1")
                || lower.startsWith("http://localhost")
                || lower.startsWith("https://127.0.0.1")
                || lower.startsWith("https://localhost");
    }

    private McpAuth() {
    }
}
