package pro.sketchware.mcp.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tool catalogue and dispatcher. Permission checks happen here so individual
 * tools cannot accidentally bypass the in-app "allow writes" / "allow builds"
 * switches.
 */
public final class McpRegistry {

    private final Map<String, McpTool> tools = new LinkedHashMap<>();

    public McpRegistry(List<McpTool> initialTools) {
        List<McpTool> copy = new ArrayList<>(initialTools);
        copy.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
        for (McpTool tool : copy) {
            if (tools.put(tool.name(), tool) != null) {
                throw new IllegalArgumentException("Duplicate MCP tool name: " + tool.name());
            }
        }
    }

    public List<McpTool> all() {
        return Collections.unmodifiableList(new ArrayList<>(tools.values()));
    }

    public McpTool find(String name) {
        return name == null ? null : tools.get(name);
    }

    public int size() {
        return tools.size();
    }

    public JsonArray toolListJson() {
        JsonArray array = new JsonArray();
        for (McpTool tool : tools.values()) {
            JsonObject entry = new JsonObject();
            entry.addProperty("name", tool.name());
            entry.addProperty("description", tool.description());
            entry.add("inputSchema", tool.inputSchema());

            JsonObject annotations = new JsonObject();
            annotations.addProperty("readOnlyHint", !tool.mutating());
            annotations.addProperty("destructiveHint", tool.mutating());
            annotations.addProperty("idempotentHint", !tool.mutating());
            annotations.addProperty("openWorldHint", false);
            entry.add("annotations", annotations);

            array.add(entry);
        }
        return array;
    }

    public McpToolResult call(McpServerContext context, String name, JsonObject args,
                              boolean allowWrite, boolean allowBuild) {
        McpTool tool = tools.get(name);
        if (tool == null) {
            return McpToolResult.error("unknown_tool",
                    "Unknown tool '" + name + "'. Call tools/list to see available tools.");
        }
        if (tool.mutating() && !allowWrite) {
            return McpToolResult.error("permission_denied",
                    "Tool '" + name + "' modifies project data, but write access is disabled in "
                            + "Sketchware Pro settings (MCP Server -> Allow writes).");
        }
        if (tool.buildOperation() && !allowBuild) {
            return McpToolResult.error("permission_denied",
                    "Tool '" + name + "' generates source or builds the project, but build access "
                            + "is disabled in Sketchware Pro settings (MCP Server -> Allow builds).");
        }
        try {
            McpToolResult result = tool.call(context, args == null ? new JsonObject() : args);
            return result == null ? McpToolResult.error("tool_failed", "Tool returned no result") : result;
        } catch (IllegalArgumentException e) {
            return McpToolResult.error("invalid_arguments", String.valueOf(e.getMessage()));
        } catch (Exception e) {
            String message = e.getMessage();
            if (message == null || message.isEmpty()) {
                message = e.getClass().getSimpleName();
            } else {
                message = e.getClass().getSimpleName() + ": " + message;
            }
            return McpToolResult.error("tool_failed", message);
        }
    }
}
