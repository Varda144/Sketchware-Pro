package pro.sketchware.mcp.server;

import com.google.gson.JsonObject;

/**
 * One MCP tool.
 *
 * <p>Implementations live in {@code pro.sketchware.mcp.server.tools} and are
 * created by {@link McpServerTools}. Tool instances are stateless; the Android
 * context and the live settings are supplied through {@link McpServerContext} on
 * every call so tools never cache a stale permission state.</p>
 */
public interface McpTool {

    String name();

    String description();

    /** JSON Schema for the tool arguments (type "object"). */
    JsonObject inputSchema();

    /** True when the tool can change project data (gated by the write permission). */
    default boolean mutating() {
        return false;
    }

    /** True when the tool triggers code generation or a build (gated by the build permission). */
    default boolean buildOperation() {
        return false;
    }

    McpToolResult call(McpServerContext context, JsonObject args) throws Exception;
}
