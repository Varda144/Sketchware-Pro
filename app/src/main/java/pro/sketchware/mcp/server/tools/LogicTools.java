package pro.sketchware.mcp.server.tools;

import com.besome.sketch.beans.BlockBean;
import com.besome.sketch.beans.ComponentBean;
import com.besome.sketch.beans.EventBean;
import com.besome.sketch.beans.ProjectFileBean;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import a.a.a.eC;
import a.a.a.hC;
import a.a.a.jC;
import pro.sketchware.mcp.server.BaseTool;
import pro.sketchware.mcp.server.JsonSchema;
import pro.sketchware.mcp.server.McpLog;
import pro.sketchware.mcp.server.McpServerContext;
import pro.sketchware.mcp.server.McpTool;
import pro.sketchware.mcp.server.McpToolResult;
import pro.sketchware.mcp.server.ToolSupport;

/**
 * Logic tools: events, block chains and components attached to a project's
 * Java files. All project data goes through the same managers the IDE uses
 * ({@code jC.a(scId)} for logic, {@code jC.b(scId)} for the file list) and every
 * mutation is persisted with {@link eC#k()}.
 */
public final class LogicTools {

    public static List<McpTool> tools() {
        List<McpTool> tools = new ArrayList<>();
        tools.add(new EventListTool());
        tools.add(new EventAddTool());
        tools.add(new EventDeleteTool());
        tools.add(new BlockListTool());
        tools.add(new BlockSetTool());
        tools.add(new ComponentListTool());
        tools.add(new ComponentAddTool());
        tools.add(new ComponentDeleteTool());
        return tools;
    }

    /**
     * Shared argument handling for the logic tools. Kept as a {@link BaseTool}
     * subclass so the protected argument helpers can be reused.
     */
    private abstract static class LogicTool extends BaseTool {

        LogicTool(Builder builder) {
            super(builder);
        }

        /** Reads {@code sc_id} and verifies that the project exists. */
        final String requireScId(McpServerContext context, JsonObject args) {
            String scId = requireString(args, "sc_id");
            context.requireProject(scId);
            return scId;
        }

        /** Reads and validates {@code file_name}, returning it unchanged. */
        final String requireJavaFileName(String scId, JsonObject args) {
            String fileName = requireString(args, "file_name");
            requireJavaFile(scId, fileName);
            return fileName;
        }

        /** Resolves a Java file name against the project's file list. */
        final ProjectFileBean requireJavaFile(String scId, String fileName) {
            if (!fileName.endsWith(".java")) {
                throw new IllegalArgumentException(
                        "'file_name' must be a .java file, got '" + fileName + "'");
            }
            hC files = jC.b(scId);
            ProjectFileBean bean = files.a(fileName);
            if (bean == null) {
                bean = findByJavaName(files.b(), fileName);
            }
            if (bean == null) {
                bean = findByJavaName(files.c(), fileName);
            }
            if (bean == null) {
                throw new IllegalArgumentException(
                        "Unknown Java file '" + fileName + "' in project '" + scId + "'");
            }
            return bean;
        }

        private static ProjectFileBean findByJavaName(List<ProjectFileBean> files, String javaName) {
            for (ProjectFileBean file : files) {
                if (javaName.equals(file.getJavaName())) {
                    return file;
                }
            }
            return null;
        }

        /** Builds one {@link BlockBean} from its JSON representation. */
        static BlockBean toBlock(JsonObject source) {
            String id = requireString(source, "id");
            String spec = optString(source, "spec", "");
            String type = optString(source, "type", "");
            String typeName = optString(source, "typeName", "");
            String opCode = optString(source, "opCode", "");
            BlockBean block = new BlockBean(id, spec, type, typeName, opCode);

            JsonArray parameters = optArray(source, "parameters");
            if (parameters != null) {
                ArrayList<String> values = new ArrayList<>();
                for (JsonElement parameter : parameters) {
                    if (parameter == null || parameter.isJsonNull()) {
                        values.add("");
                    } else if (parameter.isJsonPrimitive()) {
                        values.add(parameter.getAsString());
                    } else {
                        throw new IllegalArgumentException(
                                "Block '" + id + "' parameters must be strings");
                    }
                }
                block.parameters = values;
            }

            block.nextBlock = optInt(source, "next_block", -1);
            block.subStack1 = optInt(source, "sub_stack1", -1);
            block.subStack2 = optInt(source, "sub_stack2", -1);
            block.color = optInt(source, "color", 0);
            return block;
        }

        /**
         * Rejects dangling chain references. Sketchware stores block ids in
         * {@code nextBlock}/{@code subStack*} (numeric strings), so a value is
         * accepted when it is -1, an id of a block in the list, or a plain list
         * index for clients that renumber blocks sequentially.
         */
        static void validateReferences(ArrayList<BlockBean> blocks) {
            Set<Integer> ids = new HashSet<>();
            for (BlockBean block : blocks) {
                try {
                    ids.add(Integer.parseInt(block.id));
                } catch (NumberFormatException ignored) {
                    // Non-numeric ids simply cannot be referenced numerically.
                }
            }
            for (BlockBean block : blocks) {
                checkReference(block.id, "next_block", block.nextBlock, ids, blocks.size());
                checkReference(block.id, "sub_stack1", block.subStack1, ids, blocks.size());
                checkReference(block.id, "sub_stack2", block.subStack2, ids, blocks.size());
            }
        }

        private static void checkReference(String blockId, String field, int value,
                                           Set<Integer> ids, int size) {
            if (value == -1 || ids.contains(value) || (value >= 0 && value < size)) {
                return;
            }
            throw new IllegalArgumentException("Block '" + blockId + "' has invalid " + field
                    + " reference " + value + " (expected -1 or the id of a block in the list)");
        }
    }

    private static final class EventListTool extends LogicTool {
        EventListTool() {
            super(new Builder("event_list",
                    "List the events (event handlers) defined for a Java file of a project.")
                    .arg("sc_id", JsonSchema.string("Project ID, e.g. 605"), null, true)
                    .arg("file_name", JsonSchema.string("Java file name, e.g. MainActivity.java"),
                            null, true));
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = requireScId(context, args);
            String fileName = requireJavaFileName(scId, args);
            JsonArray events = new JsonArray();
            for (EventBean event : jC.a(scId).g(fileName)) {
                JsonObject entry = new JsonObject();
                entry.addProperty("target_id", event.targetId);
                entry.addProperty("event_name", event.eventName);
                entry.addProperty("event_type", event.eventType);
                entry.addProperty("target_type", event.targetType);
                entry.addProperty("event_key", event.getEventKey());
                events.add(entry);
            }
            JsonObject result = new JsonObject();
            result.add("events", events);
            return McpToolResult.ok(result);
        }
    }

    private static final class EventAddTool extends LogicTool {
        EventAddTool() {
            super(new Builder("event_add",
                    "Add a new event (event handler) to a Java file. The event key is "
                            + "'<target_id>_<event_name>'.")
                    .arg("sc_id", JsonSchema.string("Project ID, e.g. 605"), null, true)
                    .arg("file_name", JsonSchema.string("Java file name, e.g. MainActivity.java"),
                            null, true)
                    .arg("event_name", JsonSchema.string("Event name, e.g. onClick"), null, true)
                    .arg("target_id", JsonSchema.string("Target view/component id, e.g. button1"),
                            null, true)
                    .arg("event_type", JsonSchema.integer(
                                    "Event type: 1 view, 2 component, 3 activity, 4 drawer view, "
                                            + "5 etc (default 1)"),
                            null, false)
                    .arg("target_type", JsonSchema.integer(
                                    "Target type id (e.g. component type; default 0)"),
                            null, false)
                    .mutating());
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = requireScId(context, args);
            String fileName = requireJavaFileName(scId, args);
            String eventName = requireString(args, "event_name");
            String targetId = requireString(args, "target_id");
            int eventType = optInt(args, "event_type", EventBean.EVENT_TYPE_VIEW);
            int targetType = optInt(args, "target_type", 0);

            eC data = jC.a(scId);
            for (EventBean existing : data.g(fileName)) {
                if (targetId.equals(existing.targetId) && eventName.equals(existing.eventName)) {
                    throw new IllegalArgumentException("Event '" + targetId + "_" + eventName
                            + "' already exists in " + fileName);
                }
            }

            EventBean event = new EventBean(eventType, targetType, targetId, eventName);
            data.a(fileName, event);
            data.k();

            String eventKey = event.getEventKey();
            McpLog.add("INFO", "event_add " + scId + " " + fileName + " " + eventKey);
            JsonObject result = new JsonObject();
            result.addProperty("event_key", eventKey);
            return McpToolResult.ok(result);
        }
    }

    private static final class EventDeleteTool extends LogicTool {
        EventDeleteTool() {
            super(new Builder("event_delete",
                    "Delete an event and its block logic from a Java file. Identify the event "
                            + "by event_key or by target_id + event_name.")
                    .arg("sc_id", JsonSchema.string("Project ID, e.g. 605"), null, true)
                    .arg("file_name", JsonSchema.string("Java file name, e.g. MainActivity.java"),
                            null, true)
                    .arg("event_key", JsonSchema.string(
                            "Event key, '<target_id>_<event_name>'"), null, false)
                    .arg("target_id", JsonSchema.string(
                            "Target id (used with event_name when event_key is omitted)"), null, false)
                    .arg("event_name", JsonSchema.string(
                            "Event name (used with target_id when event_key is omitted)"), null, false)
                    .mutating());
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = requireScId(context, args);
            ProjectFileBean file = requireJavaFile(scId, requireString(args, "file_name"));
            String fileName = file.getJavaName();
            String eventKey = optString(args, "event_key", null);
            String targetId = optString(args, "target_id", null);
            String eventName = optString(args, "event_name", null);
            if (eventKey == null && (targetId == null || eventName == null)) {
                throw new IllegalArgumentException(
                        "Provide 'event_key' or both 'target_id' and 'event_name'");
            }

            eC data = jC.a(scId);
            int before = data.g(fileName).size();
            EventBean match = null;
            for (EventBean event : data.g(fileName)) {
                boolean matches = eventKey != null
                        ? eventKey.equals(event.getEventKey())
                        : targetId.equals(event.targetId) && eventName.equals(event.eventName);
                if (matches) {
                    match = event;
                    break;
                }
            }

            String key;
            if (match != null) {
                key = match.getEventKey();
                EventBean.deleteEvent(scId, match, file);
            } else {
                String resolvedTargetId = targetId;
                String resolvedEventName = eventName;
                if (eventKey != null) {
                    int separator = eventKey.indexOf('_');
                    if (separator <= 0 || separator == eventKey.length() - 1) {
                        throw new IllegalArgumentException("Invalid event_key '" + eventKey
                                + "', expected '<target_id>_<event_name>'");
                    }
                    resolvedTargetId = eventKey.substring(0, separator);
                    resolvedEventName = eventKey.substring(separator + 1);
                }
                key = resolvedTargetId + "_" + resolvedEventName;
                data.d(fileName, resolvedTargetId, resolvedEventName);
                data.k(fileName, key);
            }
            int after = data.g(fileName).size();
            data.k();

            McpLog.add("INFO", "event_delete " + scId + " " + fileName + " " + key);
            JsonObject result = new JsonObject();
            result.addProperty("event_key", key);
            result.addProperty("deleted", after < before);
            return McpToolResult.ok(result);
        }
    }

    private static final class BlockListTool extends LogicTool {
        BlockListTool() {
            super(new Builder("block_list",
                    "List the blocks stored for one event's logic. Blocks are returned as "
                            + "BlockBean objects (id, spec, type, typeName, opCode, parameters, "
                            + "nextBlock, subStack1, subStack2, color).")
                    .arg("sc_id", JsonSchema.string("Project ID, e.g. 605"), null, true)
                    .arg("file_name", JsonSchema.string("Java file name, e.g. MainActivity.java"),
                            null, true)
                    .arg("event_key", JsonSchema.string(
                            "Event key, '<target_id>_<event_name>'"), null, true));
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = requireScId(context, args);
            String fileName = requireJavaFileName(scId, args);
            String eventKey = requireString(args, "event_key");
            ArrayList<BlockBean> blocks = jC.a(scId).a(fileName, eventKey);
            JsonObject result = new JsonObject();
            // Plain Gson keeps public fields such as id/opCode/nextBlock that the
            // @Expose-only bean adapter would drop.
            result.add("blocks", ToolSupport.gson().toJsonTree(blocks));
            return McpToolResult.ok(result);
        }
    }

    private static final class BlockSetTool extends LogicTool {
        BlockSetTool() {
            super(new Builder("block_set",
                    "Replace the whole block chain of an event. Each block needs an id and may "
                            + "define spec, type, typeName, opCode, parameters, next_block, "
                            + "sub_stack1, sub_stack2 and color.")
                    .arg("sc_id", JsonSchema.string("Project ID, e.g. 605"), null, true)
                    .arg("file_name", JsonSchema.string("Java file name, e.g. MainActivity.java"),
                            null, true)
                    .arg("event_key", JsonSchema.string(
                            "Event key, '<target_id>_<event_name>'"), null, true)
                    .arg("blocks", JsonSchema.array("Blocks of the chain", blockSchema()), null, true)
                    .mutating());
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = requireScId(context, args);
            String fileName = requireJavaFileName(scId, args);
            String eventKey = requireString(args, "event_key");
            JsonArray blocksArray = requireArray(args, "blocks");

            ArrayList<BlockBean> blocks = new ArrayList<>();
            for (JsonElement element : blocksArray) {
                if (element == null || !element.isJsonObject()) {
                    throw new IllegalArgumentException("Each entry of 'blocks' must be an object");
                }
                blocks.add(toBlock(element.getAsJsonObject()));
            }
            validateReferences(blocks);

            eC data = jC.a(scId);
            data.a(fileName, eventKey, blocks);
            data.k();

            McpLog.add("INFO", "block_set " + scId + " " + fileName + " " + eventKey
                    + " (" + blocks.size() + " blocks)");
            JsonObject result = new JsonObject();
            result.addProperty("count", blocks.size());
            return McpToolResult.ok(result);
        }
    }

    private static final class ComponentListTool extends LogicTool {
        ComponentListTool() {
            super(new Builder("component_list",
                    "List the components (Intent, Timer, Firebase, ...) of a Java file.")
                    .arg("sc_id", JsonSchema.string("Project ID, e.g. 605"), null, true)
                    .arg("file_name", JsonSchema.string("Java file name, e.g. MainActivity.java"),
                            null, true));
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = requireScId(context, args);
            String fileName = requireJavaFileName(scId, args);
            JsonArray components = new JsonArray();
            for (ComponentBean component : jC.a(scId).e(fileName)) {
                JsonObject entry = new JsonObject();
                entry.addProperty("component_id", component.componentId);
                entry.addProperty("type", component.type);
                entry.addProperty("param1", component.param1);
                entry.addProperty("param2", component.param2);
                entry.addProperty("param3", component.param3);
                components.add(entry);
            }
            JsonObject result = new JsonObject();
            result.add("components", components);
            return McpToolResult.ok(result);
        }
    }

    private static final class ComponentAddTool extends LogicTool {
        ComponentAddTool() {
            super(new Builder("component_add",
                    "Add a component to a Java file. 'type' is the ComponentBean type id "
                            + "(1-31); param1..param3 depend on the component type.")
                    .arg("sc_id", JsonSchema.string("Project ID, e.g. 605"), null, true)
                    .arg("file_name", JsonSchema.string("Java file name, e.g. MainActivity.java"),
                            null, true)
                    .arg("type", JsonSchema.integer("Component type id (1-31)"), null, true)
                    .arg("component_id", JsonSchema.string(
                            "Component id/name, e.g. intent1"), null, true)
                    .arg("param1", JsonSchema.string(
                            "First parameter (meaning depends on the type)"), null, false)
                    .arg("param2", JsonSchema.string("Second parameter"), null, false)
                    .arg("param3", JsonSchema.string("Third parameter"), null, false)
                    .mutating());
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = requireScId(context, args);
            String fileName = requireJavaFileName(scId, args);
            int type = requireInt(args, "type");
            if (type < 1 || type > 31) {
                throw new IllegalArgumentException(
                        "'type' must be a component type id between 1 and 31");
            }
            String componentId = requireString(args, "component_id");
            String param1 = optString(args, "param1", null);
            String param2 = optString(args, "param2", null);
            String param3 = optString(args, "param3", null);

            eC data = jC.a(scId);
            for (ComponentBean existing : data.e(fileName)) {
                if (componentId.equals(existing.componentId)) {
                    throw new IllegalArgumentException(
                            "Component '" + componentId + "' already exists in " + fileName);
                }
            }

            // Verified eC add API: a(file, type, componentId[, param1]).
            if (param1 != null) {
                data.a(fileName, type, componentId, param1);
            } else {
                data.a(fileName, type, componentId);
            }
            if (param2 != null || param3 != null) {
                for (ComponentBean added : data.e(fileName)) {
                    if (componentId.equals(added.componentId)) {
                        if (param2 != null) {
                            added.param2 = param2;
                        }
                        if (param3 != null) {
                            added.param3 = param3;
                        }
                        break;
                    }
                }
            }
            data.k();

            McpLog.add("INFO", "component_add " + scId + " " + fileName + " " + componentId);
            JsonObject result = new JsonObject();
            result.addProperty("component_id", componentId);
            result.addProperty("type", type);
            return McpToolResult.ok(result);
        }
    }

    private static final class ComponentDeleteTool extends LogicTool {
        ComponentDeleteTool() {
            super(new Builder("component_delete",
                    "Delete a component from a Java file by component id.")
                    .arg("sc_id", JsonSchema.string("Project ID, e.g. 605"), null, true)
                    .arg("file_name", JsonSchema.string("Java file name, e.g. MainActivity.java"),
                            null, true)
                    .arg("component_id", JsonSchema.string(
                            "Component id/name, e.g. intent1"), null, true)
                    .mutating());
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = requireScId(context, args);
            String fileName = requireJavaFileName(scId, args);
            String componentId = requireString(args, "component_id");

            eC data = jC.a(scId);
            ComponentBean match = null;
            for (ComponentBean component : data.e(fileName)) {
                if (componentId.equals(component.componentId)) {
                    match = component;
                    break;
                }
            }
            if (match == null) {
                throw new IllegalArgumentException(
                        "Component '" + componentId + "' not found in " + fileName);
            }
            // Verified eC delete API: b(file, component) removes the bean and its references.
            data.b(fileName, match);
            data.k();

            McpLog.add("INFO", "component_delete " + scId + " " + fileName + " " + componentId);
            JsonObject result = new JsonObject();
            result.addProperty("component_id", componentId);
            result.addProperty("deleted", true);
            return McpToolResult.ok(result);
        }
    }

    /** Schema for one entry of the {@code blocks} argument of {@code block_set}. */
    private static JsonObject blockSchema() {
        JsonObject schema = JsonSchema.objectSchema("One block");
        JsonObject properties = new JsonObject();
        properties.add("id", JsonSchema.string("Block id (numeric string, unique per event)"));
        properties.add("spec", JsonSchema.string("Block spec, e.g. %s"));
        properties.add("type", JsonSchema.string("Type code, e.g. s or v"));
        properties.add("typeName", JsonSchema.string("Type name, e.g. String"));
        properties.add("opCode", JsonSchema.string("Operation code, e.g. setVar"));
        properties.add("parameters", JsonSchema.array("Parameter values",
                JsonSchema.string("Parameter value")));
        properties.add("next_block", JsonSchema.integer("Id of the next block, or -1"));
        properties.add("sub_stack1", JsonSchema.integer("Id of sub stack 1's first block, or -1"));
        properties.add("sub_stack2", JsonSchema.integer("Id of sub stack 2's first block, or -1"));
        properties.add("color", JsonSchema.integer("Block colour"));
        schema.add("properties", properties);
        JsonArray required = new JsonArray();
        required.add("id");
        schema.add("required", required);
        return schema;
    }

    private LogicTools() {
    }
}
