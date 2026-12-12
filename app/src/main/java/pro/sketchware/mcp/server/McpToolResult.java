package pro.sketchware.mcp.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/**
 * Result of a single MCP tool invocation. MCP expects a {@code content} array
 * plus an optional {@code structuredContent} object and an {@code isError}
 * flag; both are built here so every tool reports errors consistently.
 */
public final class McpToolResult {

    private final String text;
    private final JsonObject structured;
    private final boolean isError;
    private final String errorCode;

    private McpToolResult(String text, JsonObject structured, boolean isError, String errorCode) {
        this.text = text == null ? "" : text;
        this.structured = structured;
        this.isError = isError;
        this.errorCode = errorCode;
    }

    public static McpToolResult ok(String text) {
        return new McpToolResult(text, null, false, null);
    }

    public static McpToolResult ok(String text, JsonObject structured) {
        return new McpToolResult(text, structured, false, null);
    }

    public static McpToolResult ok(JsonObject structured) {
        return new McpToolResult(structured.toString(), structured, false, null);
    }

    public static McpToolResult error(String code, String message) {
        return new McpToolResult(message, null, true, code);
    }

    public boolean isError() {
        return isError;
    }

    public String text() {
        return text;
    }

    public String errorCode() {
        return errorCode;
    }

    public JsonObject toJson() {
        JsonObject content = new JsonObject();
        content.addProperty("type", "text");
        content.addProperty("text", text);

        JsonArray contents = new JsonArray();
        contents.add(content);

        JsonObject result = new JsonObject();
        result.add("content", contents);
        result.addProperty("isError", isError);
        if (structured != null) {
            result.add("structuredContent", structured);
        }
        if (isError && errorCode != null) {
            JsonObject meta = new JsonObject();
            meta.addProperty("errorCode", errorCode);
            result.add("_meta", meta);
        }
        return result;
    }
}
