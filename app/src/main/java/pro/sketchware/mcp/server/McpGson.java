package pro.sketchware.mcp.server;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/**
 * Gson instances used by the embedded MCP server.
 *
 * <p>Sketchware's data beans only expose a subset of their fields through
 * {@code @Expose}. Serialising with {@code excludeFieldsWithoutExposeAnnotation()}
 * keeps tool payloads small and avoids dumping runtime-only fields such as
 * {@code classInfo}.</p>
 */
public final class McpGson {

    private static final Gson BEANS = new GsonBuilder()
            .excludeFieldsWithoutExposeAnnotation()
            .serializeNulls()
            .create();

    private static final Gson PLAIN = new GsonBuilder()
            .serializeNulls()
            .create();

    public static Gson beans() {
        return BEANS;
    }

    public static Gson plain() {
        return PLAIN;
    }

    private McpGson() {
    }
}
