package pro.sketchware.mcp.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/**
 * Static MCP resources. They expose server metadata and the live tool
 * catalogue; project data is intentionally served through tools so permission
 * checks apply.
 */
public final class McpResources {

    public static final String URI_SERVER_INFO = "sketchware://server/info";
    public static final String URI_TOOL_CATALOGUE = "sketchware://server/tools";
    public static final String URI_USAGE = "sketchware://docs/usage";

    public static JsonObject list() {
        JsonArray resources = new JsonArray();
        resources.add(resource(URI_SERVER_INFO, "Sketchware MCP server information",
                "Runtime status, endpoint policy and enabled permissions.", "application/json"));
        resources.add(resource(URI_TOOL_CATALOGUE, "Sketchware MCP tool catalogue",
                "Names, descriptions and JSON schemas of every registered tool.",
                "application/json"));
        resources.add(resource(URI_USAGE, "Sketchware MCP usage guide",
                "How to connect OpenCode, Claude Code, Codex or Hermes and which tools to call.",
                "text/markdown"));

        JsonObject result = new JsonObject();
        result.add("resources", resources);
        return result;
    }

    public static JsonObject read(McpServerContext context, JsonObject params) {
        String uri = params.has("uri") ? params.get("uri").getAsString() : null;
        if (uri == null || uri.isEmpty()) {
            throw new IllegalArgumentException("Missing resource uri");
        }
        String mimeType;
        String text;
        switch (uri) {
            case URI_SERVER_INFO:
                mimeType = "application/json";
                text = serverInfo(context).toString();
                break;
            case URI_TOOL_CATALOGUE:
                mimeType = "application/json";
                JsonObject tools = new JsonObject();
                tools.add("tools", McpServerTools.lastRegistry() == null
                        ? new JsonArray() : McpServerTools.lastRegistry().toolListJson());
                text = tools.toString();
                break;
            case URI_USAGE:
                mimeType = "text/markdown";
                text = USAGE;
                break;
            default:
                throw new IllegalArgumentException("Unknown resource '" + uri + "'");
        }

        JsonObject content = new JsonObject();
        content.addProperty("uri", uri);
        content.addProperty("mimeType", mimeType);
        content.addProperty("text", text);
        JsonArray contents = new JsonArray();
        contents.add(content);
        JsonObject result = new JsonObject();
        result.add("contents", contents);
        return result;
    }

    private static JsonObject serverInfo(McpServerContext context) {
        JsonObject info = new JsonObject();
        info.addProperty("name", McpServer.NAME);
        info.addProperty("protocolVersion", McpServer.DEFAULT_PROTOCOL_VERSION);
        info.addProperty("endpoint", context.config() == null ? "" : context.config().endpointUrl());
        info.addProperty("allowWrites", context.allowWrite());
        info.addProperty("allowBuilds", context.allowBuild());
        info.addProperty("requireToken", context.requireToken());
        return info;
    }

    private static JsonObject resource(String uri, String name, String description, String mimeType) {
        JsonObject resource = new JsonObject();
        resource.addProperty("uri", uri);
        resource.addProperty("name", name);
        resource.addProperty("description", description);
        resource.addProperty("mimeType", mimeType);
        return resource;
    }

    private static final String USAGE = "# Sketchware Pro MCP\n\n"
            + "Endpoint: `POST http://<device-ip>:8765/mcp`\n\n"
            + "## OpenCode (`opencode.json`)\n\n"
            + "```json\n"
            + "{\n"
            + "  \"mcp\": {\n"
            + "    \"sketchware\": {\n"
            + "      \"type\": \"remote\",\n"
            + "      \"url\": \"http://127.0.0.1:8765/mcp\",\n"
            + "      \"headers\": { \"Authorization\": \"Bearer <token>\" }\n"
            + "    }\n"
            + "  }\n"
            + "}\n"
            + "```\n\n"
            + "## Claude Code\n\n"
            + "```bash\n"
            + "claude mcp add --transport http sketchware http://127.0.0.1:8765/mcp \\\n"
            + "  --header \"Authorization: Bearer <token>\"\n"
            + "```\n\n"
            + "## Codex (`~/.codex/config.toml`)\n\n"
            + "```toml\n"
            + "[mcp_servers.sketchware]\n"
            + "url = \"http://127.0.0.1:8765/mcp\"\n"
            + "bearer_token_env_var = \"SKETCHWARE_MCP_TOKEN\"\n"
            + "```\n\n"
            + "Use `tools/list` to discover tools, then call e.g. "
            + "`project_list`, `view_list`, `block_set`, `code_generate`, `build_project`.\n";

    private McpResources() {
    }
}
