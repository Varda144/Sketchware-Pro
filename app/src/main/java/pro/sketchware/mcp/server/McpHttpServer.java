package pro.sketchware.mcp.server;

import com.google.gson.JsonObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Minimal HTTP/1.1 transport for the MCP streamable-HTTP endpoint.
 *
 * <p>Implemented with plain sockets because Android has no
 * {@code com.sun.net.httpserver}. One endpoint ({@code POST /mcp}) carries
 * JSON-RPC; {@code GET /health} is an unauthenticated liveness probe that
 * exposes no project data.</p>
 */
public final class McpHttpServer {

    private static final int MAX_HEADER_BYTES = 64 * 1024;
    private static final int MAX_BODY_BYTES = 8 * 1024 * 1024;
    private static final int MAX_CONNECTIONS = 32;
    private static final int SOCKET_TIMEOUT_MILLIS = 30_000;

    private final McpConfig config;
    private final McpServer server;
    private final McpRegistry registry;
    private final McpServerContext context;
    private final McpRateLimiter rateLimiter = new McpRateLimiter();
    private final Set<Socket> connections = Collections.synchronizedSet(new HashSet<>());
    private final Set<String> clients = Collections.synchronizedSet(new HashSet<>());

    private ServerSocket serverSocket;
    private ExecutorService executor;
    private Thread acceptThread;
    private volatile boolean running;
    private volatile long startedAt;

    public McpHttpServer(McpConfig config, McpServer server, McpRegistry registry,
                         McpServerContext context) {
        this.config = config;
        this.server = server;
        this.registry = registry;
        this.context = context;
    }

    public synchronized void start() throws IOException {
        if (running) {
            return;
        }
        if (config.isBindLan() && config.getToken().isEmpty()) {
            throw new IOException("Refusing to expose MCP on the LAN without an access token");
        }
        InetAddress address = config.isBindLan() ? null : InetAddress.getByName("127.0.0.1");
        ServerSocket socket = new ServerSocket();
        socket.setReuseAddress(true);
        socket.bind(new InetSocketAddress(address, config.getPort()), 32);
        serverSocket = socket;
        startedAt = System.currentTimeMillis();
        running = true;

        executor = Executors.newFixedThreadPool(4, new ThreadFactory() {
            private final AtomicInteger counter = new AtomicInteger();

            @Override
            public Thread newThread(Runnable runnable) {
                Thread thread = new Thread(runnable, "mcp-http-" + counter.incrementAndGet());
                thread.setDaemon(true);
                return thread;
            }
        });
        acceptThread = new Thread(this::acceptLoop, "mcp-http-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        McpLog.add("INFO", "MCP listening on " + boundAddress() + ":" + config.getPort()
                + (config.isBindLan() ? " (LAN, token required)" : " (localhost)"));

        McpServerTools.setLastRegistry(registry);
    }

    public synchronized void stop() {
        running = false;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
            serverSocket = null;
        }
        synchronized (connections) {
            for (Socket socket : connections) {
                closeQuietly(socket);
            }
            connections.clear();
        }
        clients.clear();
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
        acceptThread = null;
        rateLimiter.reset();
        McpLog.add("INFO", "MCP server stopped");
    }

    public boolean isRunning() {
        return running;
    }

    public int getPort() {
        return config.getPort();
    }

    public String boundAddress() {
        return config.isBindLan() ? "0.0.0.0" : "127.0.0.1";
    }

    public int getClientCount() {
        return clients.size();
    }

    public JsonObject statusJson() {
        JsonObject status = new JsonObject();
        status.addProperty("running", running);
        status.addProperty("address", boundAddress());
        status.addProperty("port", config.getPort());
        status.addProperty("endpoint", "http://" + boundAddress() + ":" + config.getPort() + "/mcp");
        status.addProperty("bindLan", config.isBindLan());
        status.addProperty("authRequired", !config.getToken().isEmpty() || config.isBindLan());
        status.addProperty("allowWrites", config.isAllowWrite());
        status.addProperty("allowBuilds", config.isAllowBuild());
        status.addProperty("tools", registry.size());
        status.addProperty("clients", getClientCount());
        status.addProperty("uptimeSeconds", running
                ? Math.max(0, (System.currentTimeMillis() - startedAt) / 1000) : 0);
        status.addProperty("lastError", config.getLastError());
        return status;
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket socket = serverSocket.accept();
                if (connections.size() >= MAX_CONNECTIONS) {
                    closeQuietly(socket);
                    continue;
                }
                socket.setSoTimeout(SOCKET_TIMEOUT_MILLIS);
                connections.add(socket);
                executor.execute(() -> {
                    try {
                        handle(socket);
                    } catch (Exception e) {
                        McpLog.add("WARN", "HTTP connection failed: " + e.getMessage());
                    } finally {
                        connections.remove(socket);
                        closeQuietly(socket);
                    }
                });
            } catch (IOException e) {
                if (running) {
                    McpLog.add("WARN", "Accept failed: " + e.getMessage());
                }
            }
        }
    }

    private void handle(Socket socket) throws IOException {
        InputStream input = socket.getInputStream();
        OutputStream output = socket.getOutputStream();

        String requestLine = readLine(input, MAX_HEADER_BYTES);
        if (requestLine == null || requestLine.isEmpty()) {
            return;
        }
        String[] parts = requestLine.split(" ");
        if (parts.length < 2) {
            send(output, 400, "application/json",
                    jsonError("Malformed HTTP request line"), null);
            return;
        }
        String method = parts[0].toUpperCase(Locale.ROOT);
        String target = parts[1];
        String path = target;
        String query = "";
        int queryIndex = target.indexOf('?');
        if (queryIndex >= 0) {
            path = target.substring(0, queryIndex);
            query = target.substring(queryIndex + 1);
        }

        Map<String, String> headers = readHeaders(input);
        String origin = headers.get("origin");

        if ("OPTIONS".equals(method)) {
            send(output, 204, null, "", corsHeaders(origin, true));
            return;
        }

        String clientKey = socket.getInetAddress() == null
                ? "unknown" : socket.getInetAddress().getHostAddress();

        if ("GET".equals(method) && "/health".equals(path)) {
            clients.add(clientKey);
            send(output, 200, "application/json", healthJson().toString(), corsHeaders(origin, false));
            return;
        }

        if (!"/mcp".equals(path)) {
            send(output, 404, "application/json", jsonError("Not found"), corsHeaders(origin, false));
            return;
        }

        if (!"POST".equals(method)) {
            Map<String, String> extra = corsHeaders(origin, false);
            extra.put("Allow", "POST, OPTIONS");
            send(output, 405, "application/json",
                    jsonError("Use POST /mcp for JSON-RPC; streaming responses are not supported"),
                    extra);
            return;
        }

        if (!McpAuth.isOriginAllowed(origin)) {
            send(output, 403, "application/json",
                    jsonError("Cross-origin browser requests are not allowed"), null);
            return;
        }

        String headerToken = bearerToken(headers);
        String queryToken = queryParameter(query, "token");
        if (!McpAuth.isAuthorized(config.getToken(), config.isBindLan(), headerToken, queryToken)) {
            Map<String, String> extra = corsHeaders(origin, false);
            extra.put("WWW-Authenticate", "Bearer realm=\"sketchware-mcp\"");
            send(output, 401, "application/json",
                    jsonError("Missing or invalid MCP access token"), extra);
            return;
        }

        if (!rateLimiter.allow(clientKey, config.getRateLimit(), 60_000L)) {
            clients.add(clientKey);
            Map<String, String> extra = corsHeaders(origin, false);
            extra.put("Retry-After", "60");
            send(output, 429, "application/json",
                    jsonError("Rate limit exceeded; try again in a minute"), extra);
            return;
        }

        String contentLength = headers.get("content-length");
        if (contentLength == null) {
            send(output, 411, "application/json",
                    jsonError("Content-Length is required"), corsHeaders(origin, false));
            return;
        }
        int length;
        try {
            length = Integer.parseInt(contentLength.trim());
        } catch (NumberFormatException e) {
            send(output, 400, "application/json",
                    jsonError("Invalid Content-Length"), corsHeaders(origin, false));
            return;
        }
        if (length < 0 || length > MAX_BODY_BYTES) {
            send(output, 413, "application/json",
                    jsonError("Request body is too large"), corsHeaders(origin, false));
            return;
        }
        if (headers.containsKey("transfer-encoding")) {
            send(output, 400, "application/json",
                    jsonError("Chunked request bodies are not supported"), corsHeaders(origin, false));
            return;
        }

        String body = readBody(input, length);
        clients.add(clientKey);

        String response;
        try {
            response = server.handleBody(context, body);
        } catch (RuntimeException e) {
            McpLog.add("ERROR", "Unhandled MCP error: " + e);
            response = jsonError("Internal server error");
        }

        Map<String, String> extra = corsHeaders(origin, false);
        extra.put("MCP-Protocol-Version", McpServer.DEFAULT_PROTOCOL_VERSION);
        if (response == null) {
            send(output, 202, null, "", extra);
        } else {
            send(output, 200, "application/json", response, extra);
        }
    }

    private JsonObject healthJson() {
        JsonObject health = new JsonObject();
        health.addProperty("status", "ok");
        health.addProperty("name", McpServer.NAME);
        health.addProperty("protocolVersion", McpServer.DEFAULT_PROTOCOL_VERSION);
        health.addProperty("tools", registry.size());
        health.addProperty("authRequired", !config.getToken().isEmpty() || config.isBindLan());
        health.addProperty("uptimeSeconds", Math.max(0,
                (System.currentTimeMillis() - startedAt) / 1000));
        return health;
    }

    private static String bearerToken(Map<String, String> headers) {
        String authorization = headers.get("authorization");
        if (authorization != null && authorization.length() > 7
                && authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return authorization.substring(7).trim();
        }
        return headers.get("x-mcp-token");
    }

    private static String queryParameter(String query, String name) {
        if (query == null || query.isEmpty()) {
            return null;
        }
        for (String pair : query.split("&")) {
            int equals = pair.indexOf('=');
            String key = equals >= 0 ? pair.substring(0, equals) : pair;
            if (!name.equals(key)) {
                continue;
            }
            String value = equals >= 0 ? pair.substring(equals + 1) : "";
            try {
                return java.net.URLDecoder.decode(value, StandardCharsets.UTF_8.name());
            } catch (Exception e) {
                return value;
            }
        }
        return null;
    }

    private static Map<String, String> corsHeaders(String origin, boolean preflight) {
        Map<String, String> headers = new HashMap<>();
        if (McpAuth.isOriginAllowed(origin) && origin != null && !origin.isEmpty()) {
            headers.put("Access-Control-Allow-Origin", origin);
        }
        if (preflight) {
            headers.put("Access-Control-Allow-Methods", "POST, GET, OPTIONS");
            headers.put("Access-Control-Allow-Headers",
                    "Authorization, Content-Type, X-MCP-Token, MCP-Protocol-Version");
            headers.put("Access-Control-Max-Age", "600");
        }
        return headers;
    }

    private static String jsonError(String message) {
        JsonObject error = new JsonObject();
        error.addProperty("code", -32000);
        error.addProperty("message", message);
        JsonObject response = new JsonObject();
        response.addProperty("jsonrpc", "2.0");
        response.add("id", com.google.gson.JsonNull.INSTANCE);
        response.add("error", error);
        return response.toString();
    }

    private static void send(OutputStream output, int status, String contentType, String body,
                             Map<String, String> extraHeaders) throws IOException {
        byte[] bytes = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        StringBuilder head = new StringBuilder();
        head.append("HTTP/1.1 ").append(status).append(' ').append(statusText(status)).append("\r\n");
        if (contentType != null) {
            head.append("Content-Type: ").append(contentType).append("; charset=utf-8\r\n");
        }
        head.append("Content-Length: ").append(bytes.length).append("\r\n");
        head.append("Connection: close\r\n");
        head.append("Cache-Control: no-store\r\n");
        head.append("X-Content-Type-Options: nosniff\r\n");
        if (extraHeaders != null) {
            for (Map.Entry<String, String> entry : extraHeaders.entrySet()) {
                head.append(entry.getKey()).append(": ").append(entry.getValue()).append("\r\n");
            }
        }
        head.append("\r\n");
        output.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
        if (bytes.length > 0) {
            output.write(bytes);
        }
        output.flush();
    }

    private static String statusText(int status) {
        switch (status) {
            case 200:
                return "OK";
            case 202:
                return "Accepted";
            case 204:
                return "No Content";
            case 400:
                return "Bad Request";
            case 401:
                return "Unauthorized";
            case 403:
                return "Forbidden";
            case 404:
                return "Not Found";
            case 405:
                return "Method Not Allowed";
            case 411:
                return "Length Required";
            case 413:
                return "Payload Too Large";
            case 429:
                return "Too Many Requests";
            default:
                return "Error";
        }
    }

    private static String readLine(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int value;
        while ((value = input.read()) != -1) {
            if (value == '\n') {
                break;
            }
            if (value != '\r') {
                buffer.write(value);
            }
            if (buffer.size() > limit) {
                throw new IOException("HTTP line too long");
            }
        }
        if (value == -1 && buffer.size() == 0) {
            return null;
        }
        return new String(buffer.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static Map<String, String> readHeaders(InputStream input) throws IOException {
        Map<String, String> headers = new HashMap<>();
        int total = 0;
        String line;
        while ((line = readLine(input, MAX_HEADER_BYTES)) != null && !line.isEmpty()) {
            total += line.length();
            if (total > MAX_HEADER_BYTES) {
                throw new IOException("HTTP headers too large");
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String value = line.substring(colon + 1).trim();
            headers.put(name, value);
        }
        return headers;
    }

    private static String readBody(InputStream input, int length) throws IOException {
        byte[] bytes = new byte[length];
        int offset = 0;
        while (offset < length) {
            int read = input.read(bytes, offset, length - offset);
            if (read == -1) {
                throw new IOException("Unexpected end of request body");
            }
            offset += read;
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }
}
