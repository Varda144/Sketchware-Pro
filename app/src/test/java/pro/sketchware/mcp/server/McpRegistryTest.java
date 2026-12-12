package pro.sketchware.mcp.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * JVM tests for the tool catalogue and the permission-gating dispatcher.
 *
 * <p>{@link McpServerContext} is passed as {@code null} on purpose: the fake
 * tools in this test never touch it, so no Android object is ever created.</p>
 */
public class McpRegistryTest {

    /** Minimal {@link McpTool} whose behaviour is configured per test. */
    private static final class FakeTool implements McpTool {
        private final String name;
        private final String description;
        private final boolean mutating;
        private final boolean buildOperation;
        private final JsonObject schema;
        private final String mode;

        FakeTool(String name, String description, boolean mutating, boolean buildOperation,
                 String mode) {
            this.name = name;
            this.description = description;
            this.mutating = mutating;
            this.buildOperation = buildOperation;
            this.schema = JsonSchema.object();
            this.mode = mode;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public String description() {
            return description;
        }

        @Override
        public JsonObject inputSchema() {
            return schema;
        }

        @Override
        public boolean mutating() {
            return mutating;
        }

        @Override
        public boolean buildOperation() {
            return buildOperation;
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            switch (mode) {
                case "null":
                    return null;
                case "illegal":
                    throw new IllegalArgumentException("bad argument");
                case "runtime":
                    throw new RuntimeException("boom");
                default:
                    return McpToolResult.ok(name + ":" + args);
            }
        }
    }

    private static FakeTool tool(String name) {
        return new FakeTool(name, "description of " + name, false, false, "ok");
    }

    @Test
    public void callDispatchesToTheRegisteredTool() {
        McpRegistry registry = new McpRegistry(Collections.singletonList(tool("echo")));

        JsonObject args = new JsonObject();
        args.addProperty("value", 42);
        McpToolResult result = registry.call(null, "echo", args, false, false);

        assertFalse(result.isError());
        assertEquals("echo:{\"value\":42}", result.text());
    }

    @Test
    public void callWithNullArgumentsPassesAnEmptyObject() {
        McpRegistry registry = new McpRegistry(Collections.singletonList(tool("echo")));

        McpToolResult result = registry.call(null, "echo", null, false, false);

        assertFalse(result.isError());
        assertEquals("echo:{}", result.text());
    }

    @Test
    public void unknownToolReturnsUnknownToolError() {
        McpRegistry registry = new McpRegistry(Collections.singletonList(tool("echo")));

        McpToolResult result = registry.call(null, "missing", new JsonObject(), true, true);

        assertTrue(result.isError());
        assertEquals("unknown_tool", result.errorCode());
        assertTrue(result.text().contains("Unknown tool 'missing'"));
        assertEquals("unknown_tool",
                result.toJson().getAsJsonObject("_meta").get("errorCode").getAsString());
    }

    @Test
    public void mutatingToolIsDeniedWhenWriteAccessIsDisabled() {
        FakeTool mutating = new FakeTool("write_tool", "writes", true, false, "ok");
        McpRegistry registry = new McpRegistry(Collections.singletonList(mutating));

        McpToolResult denied = registry.call(null, "write_tool", new JsonObject(), false, true);
        assertTrue(denied.isError());
        assertEquals("permission_denied", denied.errorCode());
        assertTrue(denied.text().contains("Allow writes"));

        McpToolResult allowed = registry.call(null, "write_tool", new JsonObject(), true, false);
        assertFalse(allowed.isError());
    }

    @Test
    public void buildToolIsDeniedWhenBuildAccessIsDisabled() {
        FakeTool builder = new FakeTool("build_tool", "builds", false, true, "ok");
        McpRegistry registry = new McpRegistry(Collections.singletonList(builder));

        McpToolResult denied = registry.call(null, "build_tool", new JsonObject(), true, false);
        assertTrue(denied.isError());
        assertEquals("permission_denied", denied.errorCode());
        assertTrue(denied.text().contains("Allow builds"));

        McpToolResult allowed = registry.call(null, "build_tool", new JsonObject(), false, true);
        assertFalse(allowed.isError());
    }

    @Test
    public void duplicateToolNamesAreRejectedAtConstruction() {
        List<McpTool> tools = Arrays.asList(tool("same"), tool("same"));

        IllegalArgumentException error =
                assertThrows(IllegalArgumentException.class, () -> new McpRegistry(tools));

        assertTrue(error.getMessage().contains("Duplicate MCP tool name: same"));
    }

    @Test
    public void toolsAreOrderedCaseInsensitively() {
        McpRegistry registry = new McpRegistry(
                Arrays.asList(tool("zeta"), tool("Alpha"), tool("beta")));

        List<McpTool> all = registry.all();
        assertEquals(3, all.size());
        assertEquals("Alpha", all.get(0).name());
        assertEquals("beta", all.get(1).name());
        assertEquals("zeta", all.get(2).name());
    }

    @Test
    public void findAndSizeReflectTheCatalogue() {
        FakeTool echo = tool("echo");
        McpRegistry registry = new McpRegistry(Collections.singletonList(echo));

        assertEquals(1, registry.size());
        assertSame(echo, registry.find("echo"));
        assertNull(registry.find("nope"));
        assertNull(registry.find(null));
    }

    @Test
    public void toolListJsonExposesNameDescriptionSchemaAndAnnotations() {
        FakeTool readOnly = tool("read_only");
        FakeTool mutating = new FakeTool("mutating", "changes data", true, false, "ok");
        McpRegistry registry = new McpRegistry(Arrays.asList(readOnly, mutating));

        JsonArray list = registry.toolListJson();
        assertEquals(2, list.size());

        JsonObject first = list.get(0).getAsJsonObject();
        assertEquals("mutating", first.get("name").getAsString());
        assertEquals("changes data", first.get("description").getAsString());
        assertEquals("object",
                first.getAsJsonObject("inputSchema").get("type").getAsString());
        JsonObject annotations = first.getAsJsonObject("annotations");
        assertFalse(annotations.get("readOnlyHint").getAsBoolean());
        assertTrue(annotations.get("destructiveHint").getAsBoolean());
        assertFalse(annotations.get("idempotentHint").getAsBoolean());
        assertFalse(annotations.get("openWorldHint").getAsBoolean());

        JsonObject second = list.get(1).getAsJsonObject();
        assertEquals("read_only", second.get("name").getAsString());
        assertTrue(second.getAsJsonObject("annotations").get("readOnlyHint").getAsBoolean());
        assertFalse(second.getAsJsonObject("annotations").get("destructiveHint").getAsBoolean());
    }

    @Test
    public void toolReturningNullBecomesToolFailed() {
        FakeTool nullTool = new FakeTool("null_tool", "returns null", false, false, "null");
        McpRegistry registry = new McpRegistry(Collections.singletonList(nullTool));

        McpToolResult result = registry.call(null, "null_tool", new JsonObject(), true, true);

        assertTrue(result.isError());
        assertEquals("tool_failed", result.errorCode());
        assertEquals("Tool returned no result", result.text());
    }

    @Test
    public void illegalArgumentExceptionBecomesInvalidArguments() {
        FakeTool illegal = new FakeTool("bad_args", "throws", false, false, "illegal");
        McpRegistry registry = new McpRegistry(Collections.singletonList(illegal));

        McpToolResult result = registry.call(null, "bad_args", new JsonObject(), true, true);

        assertTrue(result.isError());
        assertEquals("invalid_arguments", result.errorCode());
        assertEquals("bad argument", result.text());
    }

    @Test
    public void otherExceptionsBecomeToolFailedWithTheExceptionName() {
        FakeTool runtime = new FakeTool("runtime", "throws", false, false, "runtime");
        McpRegistry registry = new McpRegistry(Collections.singletonList(runtime));

        McpToolResult result = registry.call(null, "runtime", new JsonObject(), true, true);

        assertTrue(result.isError());
        assertEquals("tool_failed", result.errorCode());
        assertEquals("RuntimeException: boom", result.text());
    }
}
