package pro.sketchware.mcp.server.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

import pro.sketchware.mcp.server.BaseTool;
import pro.sketchware.mcp.server.JsonSchema;
import pro.sketchware.mcp.server.McpLog;
import pro.sketchware.mcp.server.McpServerContext;
import pro.sketchware.mcp.server.McpServerController;
import pro.sketchware.mcp.server.McpTool;
import pro.sketchware.mcp.server.McpToolResult;

/** Diagnostics tools: server status and recent MCP log lines. */
public final class ServerTools {

    public static List<McpTool> tools() {
        List<McpTool> tools = new ArrayList<>();
        tools.add(new ServerStatusTool());
        tools.add(new ServerLogTool());
        return tools;
    }

    private static final class ServerStatusTool extends BaseTool {
        ServerStatusTool() {
            super(new Builder("server_status",
                    "Report MCP server runtime status: address, port, auth mode, permissions, "
                            + "uptime, connected clients and tool count."));
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            JsonObject status = McpServerController.get().statusJson();
            status.addProperty("version", McpServerController.VERSION);
            status.addProperty("allowWrites", context.allowWrite());
            status.addProperty("allowBuilds", context.allowBuild());
            return McpToolResult.ok(status);
        }
    }

    private static final class ServerLogTool extends BaseTool {
        ServerLogTool() {
            super(new Builder("server_logs",
                    "Return the most recent MCP server log lines for troubleshooting.")
                    .arg("lines", JsonSchema.integer("Number of lines to return (1-200, default 50)"),
                            null, false));
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            int lines = Math.max(1, Math.min(200, optInt(args, "lines", 50)));
            JsonObject result = new JsonObject();
            JsonArray entries = new JsonArray();
            for (McpLog.Entry entry : McpLog.snapshot()) {
                entries.add(entry.format());
            }
            result.add("entries", entries);
            result.addProperty("tail", McpLog.tail(lines));
            return McpToolResult.ok(result);
        }
    }

    private ServerTools() {
    }
}
