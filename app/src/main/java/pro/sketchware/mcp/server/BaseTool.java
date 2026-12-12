package pro.sketchware.mcp.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Convenience base class for tools. Handles schema assembly and argument
 * coercion so each tool only contains real logic.
 */
public abstract class BaseTool implements McpTool {

    private final String name;
    private final String description;
    private final JsonObject schema;
    private final boolean mutating;
    private final boolean buildOperation;

    protected BaseTool(Builder builder) {
        this.name = builder.name;
        this.description = builder.description;
        this.schema = builder.schema;
        this.mutating = builder.mutating;
        this.buildOperation = builder.buildOperation;
    }

    @Override
    public final String name() {
        return name;
    }

    @Override
    public final String description() {
        return description;
    }

    @Override
    public final JsonObject inputSchema() {
        return schema;
    }

    @Override
    public final boolean mutating() {
        return mutating;
    }

    @Override
    public final boolean buildOperation() {
        return buildOperation;
    }

    protected static JsonObject requireObject(JsonObject args, String key) {
        JsonObject value = optObject(args, key);
        if (value == null) {
            throw new IllegalArgumentException("Missing required object argument '" + key + "'");
        }
        return value;
    }

    protected static JsonArray requireArray(JsonObject args, String key) {
        JsonArray value = optArray(args, key);
        if (value == null) {
            throw new IllegalArgumentException("Missing required array argument '" + key + "'");
        }
        return value;
    }

    protected static String requireString(JsonObject args, String key) {
        String value = optString(args, key, null);
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException("Missing required argument '" + key + "'");
        }
        return value.trim();
    }

    protected static String optString(JsonObject args, String key, String fallback) {
        JsonElement element = args.get(key);
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()) {
            return fallback;
        }
        String value = element.getAsString();
        return value == null || value.isEmpty() ? fallback : value;
    }

    protected static int optInt(JsonObject args, String key, int fallback) {
        JsonElement element = args.get(key);
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()) {
            return fallback;
        }
        try {
            return element.getAsInt();
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Argument '" + key + "' must be an integer");
        }
    }

    protected static int requireInt(JsonObject args, String key) {
        JsonElement element = args.get(key);
        if (element == null || element.isJsonNull()) {
            throw new IllegalArgumentException("Missing required argument '" + key + "'");
        }
        return optInt(args, key, 0);
    }

    protected static boolean optBoolean(JsonObject args, String key, boolean fallback) {
        JsonElement element = args.get(key);
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()) {
            return fallback;
        }
        return element.getAsBoolean();
    }

    protected static JsonObject optObject(JsonObject args, String key) {
        JsonElement element = args.get(key);
        if (element == null || element.isJsonNull() || !element.isJsonObject()) {
            return null;
        }
        return element.getAsJsonObject();
    }

    protected static JsonArray optArray(JsonObject args, String key) {
        JsonElement element = args.get(key);
        if (element == null || element.isJsonNull() || !element.isJsonArray()) {
            return null;
        }
        return element.getAsJsonArray();
    }

    public static final class Builder {
        private final String name;
        private final String description;
        private final JsonObject schema = JsonSchema.object();
        private boolean mutating;
        private boolean buildOperation;

        public Builder(String name, String description) {
            this.name = name;
            this.description = description;
        }

        public Builder arg(String name, JsonObject schema, String description, boolean required) {
            if (description != null && !description.isEmpty()) {
                schema.addProperty("description", description);
            }
            ((JsonObject) this.schema.get("properties")).add(name, schema);
            if (required) {
                JsonArray requiredArray = this.schema.has("required")
                        ? this.schema.getAsJsonArray("required") : new JsonArray();
                requiredArray.add(name);
                this.schema.add("required", requiredArray);
            }
            return this;
        }

        public Builder arg(String name, String type, String description, boolean required) {
            return arg(name, JsonSchema.base(type, description), null, required);
        }

        public Builder mutating() {
            this.mutating = true;
            return this;
        }

        public Builder buildOperation() {
            this.buildOperation = true;
            return this;
        }

        public String name() {
            return name;
        }
    }
}
