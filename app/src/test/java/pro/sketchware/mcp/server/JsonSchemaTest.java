package pro.sketchware.mcp.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * JVM tests for the small JSON Schema builder used by tool input schemas.
 * Only Gson is involved, so these run on a plain JVM.
 */
public class JsonSchemaTest {

    @Test
    public void objectStartsWithTypeAndEmptyProperties() {
        JsonObject schema = JsonSchema.object();

        assertEquals("object", schema.get("type").getAsString());
        assertTrue(schema.get("properties").isJsonObject());
        assertEquals(0, schema.getAsJsonObject("properties").size());
        assertFalse(schema.has("required"));
    }

    @Test
    public void stringSchemaHasTypeAndDescription() {
        JsonObject schema = JsonSchema.string("Project id");

        assertEquals("string", schema.get("type").getAsString());
        assertEquals("Project id", schema.get("description").getAsString());
    }

    @Test
    public void integerNumberAndBooleanSchemasUseTheRightTypeNames() {
        assertEquals("integer", JsonSchema.integer("count").get("type").getAsString());
        assertEquals("number", JsonSchema.number("ratio").get("type").getAsString());
        assertEquals("boolean", JsonSchema.bool("flag").get("type").getAsString());
    }

    @Test
    public void baseOmitsEmptyDescriptions() {
        JsonObject withoutDescription = JsonSchema.base("string", null);
        assertFalse(withoutDescription.has("description"));

        JsonObject withEmptyDescription = JsonSchema.base("string", "");
        assertFalse(withEmptyDescription.has("description"));

        JsonObject withDescription = JsonSchema.base("string", "kept");
        assertEquals("kept", withDescription.get("description").getAsString());
    }

    @Test
    public void arraySchemaEmbedsTheItemSchema() {
        JsonObject items = JsonSchema.string("a view id");
        JsonObject schema = JsonSchema.array("Views to add", items);

        assertEquals("array", schema.get("type").getAsString());
        assertEquals("Views to add", schema.get("description").getAsString());
        assertEquals("string", schema.getAsJsonObject("items").get("type").getAsString());
        assertEquals("a view id",
                schema.getAsJsonObject("items").get("description").getAsString());
    }

    @Test
    public void objectSchemaCarriesADescription() {
        JsonObject schema = JsonSchema.objectSchema("Block arguments");

        assertEquals("object", schema.get("type").getAsString());
        assertEquals("Block arguments", schema.get("description").getAsString());
        assertFalse(schema.has("properties"));
    }

    @Test
    public void stringEnumListsValuesInOrder() {
        JsonObject schema = JsonSchema.stringEnum("File type", "activity", "layout", "menu");

        assertEquals("string", schema.get("type").getAsString());
        assertEquals("File type", schema.get("description").getAsString());
        JsonArray values = schema.getAsJsonArray("enum");
        assertEquals(3, values.size());
        assertEquals("activity", values.get(0).getAsString());
        assertEquals("layout", values.get(1).getAsString());
        assertEquals("menu", values.get(2).getAsString());
    }

    @Test
    public void stringEnumWithNoValuesStillHasAnEmptyEnumArray() {
        JsonObject schema = JsonSchema.stringEnum("Nothing to choose");

        assertTrue(schema.has("enum"));
        assertEquals(0, schema.getAsJsonArray("enum").size());
    }
}
