package pro.sketchware.mcp.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/** Static MCP prompts that teach clients the intended workflow. */
public final class McpPrompts {

    public static JsonObject list() {
        JsonArray prompts = new JsonArray();
        prompts.add(prompt("build_sketchware_app",
                "Create or update a Sketchware project and build a debug APK.",
                new String[]{"project_id", "requirement"}));
        prompts.add(prompt("inspect_project",
                "Summarize a project's screens, events, libraries and permissions.",
                new String[]{"project_id"}));
        prompts.add(prompt("add_screen",
                "Add a new activity screen with a ready-to-edit layout.",
                new String[]{"project_id", "screen_name"}));

        JsonObject result = new JsonObject();
        result.add("prompts", prompts);
        return result;
    }

    public static JsonObject get(JsonObject params) {
        String name = params.has("name") ? params.get("name").getAsString() : null;
        JsonObject arguments = params.has("arguments") && params.get("arguments").isJsonObject()
                ? params.getAsJsonObject("arguments") : new JsonObject();
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("Missing prompt name");
        }

        String text;
        switch (name) {
            case "build_sketchware_app":
                text = "Use the Sketchware Pro MCP tools to satisfy this requirement: "
                        + argument(arguments, "requirement", "(describe the app)")
                        + "\n\nProject id: " + argument(arguments, "project_id", "(discover it)")
                        + "\n\nSteps: project_get, view_list, view_add/view_update, event_add and "
                        + "block_set for event logic, code_generate to verify output, then "
                        + "build_start and poll build_status. Report the APK path or the exact "
                        + "compile error.";
                break;
            case "inspect_project":
                text = "Inspect Sketchware project " + argument(arguments, "project_id", "(discover it)")
                        + ". Call project_get, project_file_list, view_list for each screen, "
                        + "event_list, library_list and permission_list. Return a concise "
                        + "structured summary.";
                break;
            case "add_screen":
                text = "Add a new screen named " + argument(arguments, "screen_name", "Screen1")
                        + " to Sketchware project " + argument(arguments, "project_id", "(discover it)")
                        + ". Use project_file_create with file_type=activity, then view_add for a "
                        + "root LinearLayout, and optionally event_add/block_set for an onCreate "
                        + "event. Return the new file names and generated source paths.";
                break;
            default:
                throw new IllegalArgumentException("Unknown prompt '" + name + "'");
        }

        JsonObject message = new JsonObject();
        message.addProperty("role", "user");
        JsonObject content = new JsonObject();
        content.addProperty("type", "text");
        content.addProperty("text", text);
        message.add("content", content);

        JsonArray messages = new JsonArray();
        messages.add(message);

        JsonObject result = new JsonObject();
        result.addProperty("description", name);
        result.add("messages", messages);
        return result;
    }

    private static String argument(JsonObject arguments, String key, String fallback) {
        if (arguments.has(key) && arguments.get(key).isJsonPrimitive()) {
            String value = arguments.get(key).getAsString();
            if (!value.trim().isEmpty()) {
                return value;
            }
        }
        return fallback;
    }

    private static JsonObject prompt(String name, String description, String[] argumentNames) {
        JsonObject prompt = new JsonObject();
        prompt.addProperty("name", name);
        prompt.addProperty("description", description);
        JsonArray arguments = new JsonArray();
        for (String argumentName : argumentNames) {
            JsonObject argument = new JsonObject();
            argument.addProperty("name", argumentName);
            argument.addProperty("required", true);
            arguments.add(argument);
        }
        prompt.add("arguments", arguments);
        return prompt;
    }

    private McpPrompts() {
    }
}
