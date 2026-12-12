package pro.sketchware.mcp.server;

import android.content.Context;

import com.google.gson.JsonObject;

import java.io.IOException;

/**
 * Process-wide owner of the embedded MCP server. The foreground service and the
 * settings screen both talk to this singleton so the server survives activity
 * recreation without being started twice.
 */
public final class McpServerController {

    public static final String VERSION = "1.0.0";

    private static final McpServerController INSTANCE = new McpServerController();

    private McpHttpServer httpServer;
    private McpRegistry registry;
    private McpServer server;
    private long startedAt;

    public static McpServerController get() {
        return INSTANCE;
    }

    public synchronized void start(Context context) throws IOException {
        if (httpServer != null && httpServer.isRunning()) {
            return;
        }
        McpConfig config = McpConfig.get(context);
        if (config.isBindLan() && config.getToken().isEmpty()) {
            throw new IOException("LAN mode requires an access token. Generate one first.");
        }
        McpLog.add("INFO", "Starting MCP server on port " + config.getPort());
        McpRegistry newRegistry = new McpRegistry(McpServerTools.create());
        McpServer newServer = new McpServer(newRegistry, VERSION);
        McpServerContext serverContext =
                new McpServerContext(context.getApplicationContext(), config);
        McpHttpServer newHttp =
                new McpHttpServer(config, newServer, newRegistry, serverContext);
        try {
            newHttp.start();
        } catch (IOException e) {
            config.setLastError(e.getMessage());
            McpLog.add("ERROR", "MCP failed to start: " + e.getMessage());
            throw e;
        }
        registry = newRegistry;
        server = newServer;
        httpServer = newHttp;
        startedAt = System.currentTimeMillis();
        config.setEnabled(true);
        config.setLastError("");
    }

    public synchronized void stop() {
        if (httpServer != null) {
            httpServer.stop();
        }
        httpServer = null;
        registry = null;
        server = null;
        startedAt = 0;
    }

    public synchronized boolean isRunning() {
        return httpServer != null && httpServer.isRunning();
    }

    public synchronized McpRegistry registry() {
        return registry;
    }

    public synchronized McpServer server() {
        return server;
    }

    public synchronized JsonObject statusJson() {
        if (httpServer == null) {
            JsonObject stopped = new JsonObject();
            stopped.addProperty("running", false);
            return stopped;
        }
        return httpServer.statusJson();
    }

    public synchronized long startedAt() {
        return startedAt;
    }

    private McpServerController() {
    }
}
