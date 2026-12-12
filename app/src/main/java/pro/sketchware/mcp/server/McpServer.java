package pro.sketchware.mcp.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

/**
 * Stateless JSON-RPC 2.0 / MCP dispatcher.
 *
 * <p>Supports the MCP lifecycle ({@code initialize}), tools, resources and
 * prompts. Transport (HTTP) lives in {@link McpHttpServer}; this class can be
 * exercised from plain JVM unit tests.</p>
 */
public final class McpServer {

    public static final String NAME = "sketchware-pro-mcp";
    public static final String DEFAULT_PROTOCOL_VERSION = "2025-06-18";

    private static final String[] SUPPORTED_PROTOCOL_VERSIONS = {
            "2024-11-05", "2025-03-26", "2025-06-18", "2025-11-25"
    };

    public static final String INSTRUCTIONS =
            "This server exposes the running Sketchware Pro Android IDE. Use project_list to "
                    + "discover projects, project_get for metadata, project_file_* to manage "
                    + "activities/custom views, view_list/view_add/view_update/view_delete to edit "
                    + "layouts, event_list/event_add/block_list/block_set for block logic, "
                    + "resource_* and permission_* for resources and the manifest, library_list/"
                    + "library_set for libraries, code_generate to render Java/XML, and "
                    + "build_start/build_status to build an APK. Builds run asynchronously: "
                    + "build_start returns an id, then poll build_status. Mutating tools require "
                    + "'Allow writes' and build tools require 'Allow builds' to be enabled in "
                    + "Sketchware Pro settings.";

    private final McpRegistry registry;
    private final String version;

    public McpServer(McpRegistry registry, String version) {
        this.registry = registry;
        this.version = version == null ? "1.0.0" : version;
    }

    public McpRegistry registry() {
        return registry;
    }

    /**
     * Handles a raw JSON payload (single object or batch array).
     *
     * @return the JSON response, or {@code null} when every message was a
     *         notification and no response must be sent.
     */
    public String handleBody(McpServerContext context, String body) {
        if (body == null || body.trim().isEmpty()) {
            return errorResponse(JsonNull.INSTANCE, -32700, "Parse error: empty body", null).toString();
        }
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(body);
        } catch (JsonSyntaxException e) {
            return errorResponse(JsonNull.INSTANCE, -32700, "Parse error", e.getMessage()).toString();
        }
        if (parsed.isJsonArray()) {
            JsonArray responses = new JsonArray();
            for (JsonElement element : parsed.getAsJsonArray()) {
                JsonObject response = handleElement(context, element);
                if (response != null) {
                    responses.add(response);
                }
            }
            return responses.size() == 0 ? null : responses.toString();
        }
        JsonObject response = handleElement(context, parsed);
        return response == null ? null : response.toString();
    }

    private JsonObject handleElement(McpServerContext context, JsonElement element) {
        if (element == null || !element.isJsonObject()) {
            return errorResponse(JsonNull.INSTANCE, -32600, "Invalid Request", null);
        }
        JsonObject request = element.getAsJsonObject();
        JsonElement id = request.get("id");
        boolean notification = id == null || id.isJsonNull();

        JsonElement methodElement = request.get("method");
        if (methodElement == null || !methodElement.isJsonPrimitive()) {
            return notification ? null
                    : errorResponse(id, -32600, "Invalid Request: missing method", null);
        }
        String method = methodElement.getAsString();
        JsonObject params = request.has("params") && request.get("params").isJsonObject()
                ? request.getAsJsonObject("params") : new JsonObject();

        try {
            JsonElement result = dispatch(context, method, params, notification);
            if (notification) {
                return null;
            }
            JsonObject response = new JsonObject();
            response.addProperty("jsonrpc", "2.0");
            response.add("id", id);
            response.add("result", result == null ? new JsonObject() : result);
            return response;
        } catch (McpRpcException e) {
            return notification ? null : errorResponse(id, e.code, e.getMessage(), e.data);
        } catch (IllegalArgumentException e) {
            return notification ? null
                    : errorResponse(id, -32602, "Invalid params: " + e.getMessage(), null);
        } catch (RuntimeException e) {
            McpLog.add("ERROR", method + " failed: " + e);
            return notification ? null
                    : errorResponse(id, -32603, "Internal error: " + safeMessage(e), null);
        }
    }

    private JsonElement dispatch(McpServerContext context, String method, JsonObject params,
                                 boolean notification) {
        switch (method) {
            case "initialize":
                return initialize(params);
            case "notifications/initialized":
            case "notifications/cancelled":
            case "notifications/progress":
                return null;
            case "ping":
                return new JsonObject();
            case "logging/setLevel":
                return new JsonObject();
            case "tools/list":
                return toolsList();
            case "tools/call":
                return toolsCall(context, params);
            case "resources/list":
                return McpResources.list();
            case "resources/read":
                return McpResources.read(context, params);
            case "resources/templates/list":
                JsonObject templates = new JsonObject();
                templates.add("resourceTemplates", new JsonArray());
                return templates;
            case "prompts/list":
                return McpPrompts.list();
            case "prompts/get":
                return McpPrompts.get(params);
            default:
                throw new McpRpcException(-32601, "Method not found: " + method, null);
        }
    }

    private JsonObject initialize(JsonObject params) {
        String requested = params.has("protocolVersion")
                ? params.get("protocolVersion").getAsString() : DEFAULT_PROTOCOL_VERSION;
        String negotiated = DEFAULT_PROTOCOL_VERSION;
        for (String supported : SUPPORTED_PROTOCOL_VERSIONS) {
            if (supported.equals(requested)) {
                negotiated = requested;
                break;
            }
        }

        JsonObject capabilities = new JsonObject();
        JsonObject tools = new JsonObject();
        tools.addProperty("listChanged", false);
        capabilities.add("tools", tools);
        JsonObject resources = new JsonObject();
        resources.addProperty("subscribe", false);
        resources.addProperty("listChanged", false);
        capabilities.add("resources", resources);
        JsonObject prompts = new JsonObject();
        prompts.addProperty("listChanged", false);
        capabilities.add("prompts", prompts);
        capabilities.add("logging", new JsonObject());

        JsonObject serverInfo = new JsonObject();
        serverInfo.addProperty("name", NAME);
        serverInfo.addProperty("title", "Sketchware Pro MCP Server");
        serverInfo.addProperty("version", version);

        JsonObject result = new JsonObject();
        result.addProperty("protocolVersion", negotiated);
        result.add("capabilities", capabilities);
        result.add("serverInfo", serverInfo);
        result.addProperty("instructions", INSTRUCTIONS);
        return result;
    }

    private JsonObject toolsList() {
        JsonObject result = new JsonObject();
        result.add("tools", registry.toolListJson());
        return result;
    }

    private JsonObject toolsCall(McpServerContext context, JsonObject params) {
        String name = params.has("name") ? params.get("name").getAsString() : null;
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("Missing tool name");
        }
        JsonObject args = params.has("arguments") && params.get("arguments").isJsonObject()
                ? params.getAsJsonObject("arguments") : new JsonObject();

        McpTool tool = registry.find(name);
        if (tool == null) {
            McpLog.add("WARN", "tools/call unknown tool " + name);
            return McpToolResult.error("unknown_tool",
                    "Unknown tool '" + name + "'. Call tools/list to see the available tools.")
                    .toJson();
        }
        boolean allowWrite = context.allowWrite();
        boolean allowBuild = context.allowBuild();
        McpToolResult result = registry.call(context, name, args, allowWrite, allowBuild);
        McpLog.add(result.isError() ? "WARN" : "INFO", "tools/call " + name
                + (result.isError() ? " -> " + result.errorCode() : " -> ok"));
        return result.toJson();
    }

    private JsonObject errorResponse(JsonElement id, int code, String message, String data) {
        JsonObject error = new JsonObject();
        error.addProperty("code", code);
        error.addProperty("message", message);
        if (data != null) {
            error.addProperty("data", data);
        }
        JsonObject response = new JsonObject();
        response.addProperty("jsonrpc", "2.0");
        response.add("id", id == null ? JsonNull.INSTANCE : id);
        response.add("error", error);
        return response;
    }

    private static String safeMessage(Throwable throwable) {
        String message = throwable.getMessage();
        return message == null || message.isEmpty() ? throwable.getClass().getSimpleName() : message;
    }

    private static final class McpRpcException extends RuntimeException {
        final int code;
        final String data;

        McpRpcException(int code, String message, String data) {
            super(message);
            this.code = code;
            this.data = data;
        }
    }
}
