package pro.sketchware.mcp.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/** Tiny helper for building JSON Schema objects without a schema library. */
public final class JsonSchema {

    public static JsonObject object() {
        JsonObject schema = new JsonObject();
        schema.addProperty("type", "object");
        schema.add("properties", new JsonObject());
        return schema;
    }

    public static JsonObject string(String description) {
        JsonObject schema = base("string", description);
        return schema;
    }

    public static JsonObject integer(String description) {
        return base("integer", description);
    }

    public static JsonObject number(String description) {
        return base("number", description);
    }

    public static JsonObject bool(String description) {
        return base("boolean", description);
    }

    public static JsonObject array(String description, JsonObject items) {
        JsonObject schema = base("array", description);
        schema.add("items", items);
        return schema;
    }

    public static JsonObject objectSchema(String description) {
        return base("object", description);
    }

    public static JsonObject stringEnum(String description, String... values) {
        JsonObject schema = string(description);
        JsonArray array = new JsonArray();
        for (String value : values) {
            array.add(value);
        }
        schema.add("enum", array);
        return schema;
    }

    public static JsonObject base(String type, String description) {
        JsonObject schema = new JsonObject();
        schema.addProperty("type", type);
        if (description != null && !description.isEmpty()) {
            schema.addProperty("description", description);
        }
        return schema;
    }

    private JsonSchema() {
    }
}
