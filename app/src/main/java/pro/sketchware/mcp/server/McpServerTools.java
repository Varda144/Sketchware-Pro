package pro.sketchware.mcp.server;

import java.util.ArrayList;
import java.util.List;

import pro.sketchware.mcp.server.tools.BuildTools;
import pro.sketchware.mcp.server.tools.CodeTools;
import pro.sketchware.mcp.server.tools.LibraryTools;
import pro.sketchware.mcp.server.tools.LogicTools;
import pro.sketchware.mcp.server.tools.ProjectTools;
import pro.sketchware.mcp.server.tools.ResourceTools;
import pro.sketchware.mcp.server.tools.ServerTools;
import pro.sketchware.mcp.server.tools.ViewTools;

/** Builds the full tool list registered with the MCP server. */
public final class McpServerTools {

    private static volatile McpRegistry lastRegistry;

    public static List<McpTool> create() {
        List<McpTool> tools = new ArrayList<>();
        tools.addAll(ProjectTools.tools());
        tools.addAll(ViewTools.tools());
        tools.addAll(LogicTools.tools());
        tools.addAll(ResourceTools.tools());
        tools.addAll(LibraryTools.tools());
        tools.addAll(CodeTools.tools());
        tools.addAll(BuildTools.tools());
        tools.addAll(ServerTools.tools());
        return tools;
    }

    static void setLastRegistry(McpRegistry registry) {
        lastRegistry = registry;
    }

    public static McpRegistry lastRegistry() {
        return lastRegistry;
    }

    private McpServerTools() {
    }
}
