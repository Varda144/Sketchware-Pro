package pro.sketchware.mcp.server;

import android.content.Context;
import android.content.SharedPreferences;

import java.security.SecureRandom;
import java.util.Locale;

/**
 * Persisted MCP server settings. All values live in a dedicated
 * SharedPreferences file so resetting the AI provider settings never disables
 * the server.
 */
public final class McpConfig {

    public static final String PREFS_NAME = "mcp_server_settings";

    public static final int DEFAULT_PORT = 8765;
    public static final int DEFAULT_RATE_LIMIT = 240;

    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_PORT = "port";
    private static final String KEY_BIND_LAN = "bind_lan";
    private static final String KEY_TOKEN = "token";
    private static final String KEY_ALLOW_WRITE = "allow_write";
    private static final String KEY_ALLOW_BUILD = "allow_build";
    private static final String KEY_RATE_LIMIT = "rate_limit";
    private static final String KEY_LAST_ERROR = "last_error";

    private final SharedPreferences prefs;

    public McpConfig(Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static McpConfig get(Context context) {
        return new McpConfig(context);
    }

    public boolean isEnabled() {
        return prefs.getBoolean(KEY_ENABLED, false);
    }

    public void setEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    public int getPort() {
        int port = prefs.getInt(KEY_PORT, DEFAULT_PORT);
        return port > 0 && port <= 65535 ? port : DEFAULT_PORT;
    }

    public void setPort(int port) {
        if (port <= 0 || port > 65535) {
            throw new IllegalArgumentException("Port must be between 1 and 65535");
        }
        prefs.edit().putInt(KEY_PORT, port).apply();
    }

    public boolean isBindLan() {
        return prefs.getBoolean(KEY_BIND_LAN, false);
    }

    public void setBindLan(boolean bindLan) {
        SharedPreferences.Editor editor = prefs.edit().putBoolean(KEY_BIND_LAN, bindLan);
        editor.apply();
        if (bindLan && getToken().isEmpty()) {
            rotateToken();
        }
    }

    public String getToken() {
        String token = prefs.getString(KEY_TOKEN, "");
        return token == null ? "" : token;
    }

    public void setToken(String token) {
        prefs.edit().putString(KEY_TOKEN, token == null ? "" : token.trim()).apply();
    }

    /** Generates (and persists) a new random bearer token. */
    public String rotateToken() {
        SecureRandom random = new SecureRandom();
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        StringBuilder builder = new StringBuilder();
        for (byte value : bytes) {
            builder.append(String.format(Locale.US, "%02x", value));
        }
        String token = builder.toString();
        setToken(token);
        return token;
    }

    public boolean isAllowWrite() {
        return prefs.getBoolean(KEY_ALLOW_WRITE, false);
    }

    public void setAllowWrite(boolean allowWrite) {
        prefs.edit().putBoolean(KEY_ALLOW_WRITE, allowWrite).apply();
    }

    public boolean isAllowBuild() {
        return prefs.getBoolean(KEY_ALLOW_BUILD, false);
    }

    public void setAllowBuild(boolean allowBuild) {
        prefs.edit().putBoolean(KEY_ALLOW_BUILD, allowBuild).apply();
    }

    public int getRateLimit() {
        int limit = prefs.getInt(KEY_RATE_LIMIT, DEFAULT_RATE_LIMIT);
        return limit > 0 ? limit : DEFAULT_RATE_LIMIT;
    }

    public void setRateLimit(int limit) {
        prefs.edit().putInt(KEY_RATE_LIMIT, Math.max(1, limit)).apply();
    }

    public String getLastError() {
        String error = prefs.getString(KEY_LAST_ERROR, "");
        return error == null ? "" : error;
    }

    public void setLastError(String error) {
        prefs.edit().putString(KEY_LAST_ERROR, error == null ? "" : error).apply();
    }

    /** URL clients should use, e.g. {@code http://127.0.0.1:8765/mcp}. */
    public String endpointUrl() {
        String host = isBindLan() ? "0.0.0.0" : "127.0.0.1";
        return "http://" + host + ":" + getPort() + "/mcp";
    }
}
