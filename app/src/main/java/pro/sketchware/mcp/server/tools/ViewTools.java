package pro.sketchware.mcp.server.tools;

import com.besome.sketch.beans.ProjectFileBean;
import com.besome.sketch.beans.ViewBean;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

import a.a.a.eC;
import a.a.a.hC;
import a.a.a.jC;
import pro.sketchware.mcp.server.BaseTool;
import pro.sketchware.mcp.server.JsonSchema;
import pro.sketchware.mcp.server.McpLog;
import pro.sketchware.mcp.server.McpServerContext;
import pro.sketchware.mcp.server.McpTool;
import pro.sketchware.mcp.server.McpToolResult;

/**
 * View designer tools: inspect the view hierarchy of a screen layout and add,
 * update or delete views. Every mutation is persisted through
 * {@code eC.k()} so the change lands on disk exactly like an edit made in the
 * design editor.
 */
public final class ViewTools {

    public static List<McpTool> tools() {
        List<McpTool> tools = new ArrayList<>();
        tools.add(new ViewListTool());
        tools.add(new ViewGetTool());
        tools.add(new ViewAddTool());
        tools.add(new ViewUpdateTool());
        tools.add(new ViewDeleteTool());
        return tools;
    }

    private static final class ViewListTool extends BaseTool {
        ViewListTool() {
            super(new Builder("view_list",
                    "List every view of a screen layout in document order. Returns the "
                            + "root view id and the flattened view objects.")
                    .arg("sc_id", JsonSchema.string("Project id"), "Project id", true)
                    .arg("file_name", JsonSchema.string("Screen file name (Java or XML name)"),
                            "Screen file name (Java or XML name)", true));
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = requireString(args, "sc_id");
            String fileName = requireString(args, "file_name");
            context.requireProject(scId);
            ProjectFileBean file = resolveFile(scId, fileName);
            eC data = jC.a(scId);
            String xmlName = file.getXmlName();

            ViewBean root = findRootView(data, xmlName);
            JsonArray views = new JsonArray();
            for (ViewBean bean : data.d(xmlName)) {
                views.add(ViewJson.serialize(bean));
            }

            JsonObject result = new JsonObject();
            result.addProperty("root", root == null ? null : root.id);
            result.add("views", views);
            return McpToolResult.ok(result);
        }
    }

    private static final class ViewGetTool extends BaseTool {
        ViewGetTool() {
            super(new Builder("view_get",
                    "Get one view of a screen layout by its view id.")
                    .arg("sc_id", JsonSchema.string("Project id"), "Project id", true)
                    .arg("file_name", JsonSchema.string("Screen file name (Java or XML name)"),
                            "Screen file name (Java or XML name)", true)
                    .arg("view_id", JsonSchema.string("View id, e.g. textview1"),
                            "View id", true));
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = requireString(args, "sc_id");
            String fileName = requireString(args, "file_name");
            String viewId = requireString(args, "view_id");
            context.requireProject(scId);
            ProjectFileBean file = resolveFile(scId, fileName);
            eC data = jC.a(scId);
            String xmlName = file.getXmlName();

            ViewBean bean = findView(data, xmlName, viewId);
            if (bean == null) {
                return McpToolResult.error("not_found",
                        "View '" + viewId + "' does not exist in " + xmlName);
            }
            return McpToolResult.ok(ViewJson.serialize(bean));
        }
    }

    private static final class ViewAddTool extends BaseTool {
        ViewAddTool() {
            super(new Builder("view_add",
                    "Add a view to a screen layout. The parent defaults to the root view and "
                            + "the index to the end of the parent's children.")
                    .arg("sc_id", JsonSchema.string("Project id"), "Project id", true)
                    .arg("file_name", JsonSchema.string("Screen file name (Java or XML name)"),
                            "Screen file name (Java or XML name)", true)
                    .arg("type", typeSchema(), null, true)
                    .arg("id", JsonSchema.string("View id; generated when omitted"), null, false)
                    .arg("parent", JsonSchema.string("Parent view id; defaults to the root view"),
                            null, false)
                    .arg("index", JsonSchema.integer("Position among the parent's children"),
                            null, false)
                    .arg("properties", JsonSchema.objectSchema(
                                    "Design properties: " + ViewJson.allowedKeys()),
                            null, false)
                    .mutating());
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = requireString(args, "sc_id");
            String fileName = requireString(args, "file_name");
            context.requireProject(scId);
            ProjectFileBean file = resolveFile(scId, fileName);
            eC data = jC.a(scId);
            String xmlName = file.getXmlName();

            JsonElement typeElement = args.get("type");
            if (typeElement == null || typeElement.isJsonNull()) {
                throw new IllegalArgumentException("Missing required argument 'type'");
            }
            int type = ViewJson.parseType(typeElement);

            ViewBean root = findRootView(data, xmlName);
            String id = optString(args, "id", null);
            if (id == null || id.trim().isEmpty()) {
                id = generateId(data, xmlName);
            } else {
                id = id.trim();
                validateViewId(id);
                if (findView(data, xmlName, id) != null) {
                    throw new IllegalArgumentException(
                            "A view with id '" + id + "' already exists in " + xmlName);
                }
            }

            String parentArg = optString(args, "parent", null);
            String parentId = parentArg == null
                    ? (root == null ? "root" : root.id)
                    : parentArg.trim();
            ViewBean parentBean = findView(data, xmlName, parentId);
            if (parentBean == null && !parentId.equals(root == null ? "root" : root.id)) {
                throw new IllegalArgumentException("Unknown parent view '" + parentId + "'");
            }
            int parentType = parentBean != null
                    ? parentBean.type
                    : (root != null ? root.type : ViewBean.VIEW_TYPE_LAYOUT_LINEAR);

            int index = optInt(args, "index", Integer.MIN_VALUE);
            if (index == Integer.MIN_VALUE) {
                index = 0;
                for (ViewBean bean : data.d(xmlName)) {
                    if (parentId.equals(bean.parent)) {
                        index = Math.max(index, bean.index + 1);
                    }
                }
            }

            ViewBean bean = new ViewBean(id, type);
            bean.parent = parentId;
            bean.parentType = parentType;
            bean.index = index;

            JsonObject properties = optObject(args, "properties");
            if (properties != null) {
                ViewJson.apply(bean, properties);
            }

            data.a(xmlName, bean);
            data.k();
            McpLog.add("INFO", "view_add " + xmlName + "/" + id);
            return McpToolResult.ok(ViewJson.serialize(bean));
        }
    }

    private static final class ViewUpdateTool extends BaseTool {
        ViewUpdateTool() {
            super(new Builder("view_update",
                    "Update design properties of an existing view. Only the provided "
                            + "properties are changed.")
                    .arg("sc_id", JsonSchema.string("Project id"), "Project id", true)
                    .arg("file_name", JsonSchema.string("Screen file name (Java or XML name)"),
                            "Screen file name (Java or XML name)", true)
                    .arg("view_id", JsonSchema.string("View id"), "View id", true)
                    .arg("properties", JsonSchema.objectSchema(
                                    "Design properties to change: " + ViewJson.allowedKeys()),
                            null, true)
                    .mutating());
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = requireString(args, "sc_id");
            String fileName = requireString(args, "file_name");
            String viewId = requireString(args, "view_id");
            JsonObject properties = requireObject(args, "properties");
            context.requireProject(scId);
            ProjectFileBean file = resolveFile(scId, fileName);
            eC data = jC.a(scId);
            String xmlName = file.getXmlName();

            ViewBean bean = findView(data, xmlName, viewId);
            if (bean == null) {
                return McpToolResult.error("not_found",
                        "View '" + viewId + "' does not exist in " + xmlName);
            }
            ViewJson.apply(bean, properties);
            data.k();
            McpLog.add("INFO", "view_update " + xmlName + "/" + viewId);
            return McpToolResult.ok(ViewJson.serialize(bean));
        }
    }

    private static final class ViewDeleteTool extends BaseTool {
        ViewDeleteTool() {
            super(new Builder("view_delete",
                    "Delete a view and all of its descendants from a screen layout. The "
                            + "root view cannot be deleted.")
                    .arg("sc_id", JsonSchema.string("Project id"), "Project id", true)
                    .arg("file_name", JsonSchema.string("Screen file name (Java or XML name)"),
                            "Screen file name (Java or XML name)", true)
                    .arg("view_id", JsonSchema.string("View id to delete"), "View id", true)
                    .mutating());
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = requireString(args, "sc_id");
            String fileName = requireString(args, "file_name");
            String viewId = requireString(args, "view_id");
            context.requireProject(scId);
            ProjectFileBean file = resolveFile(scId, fileName);
            eC data = jC.a(scId);
            String xmlName = file.getXmlName();

            ViewBean root = findRootView(data, xmlName);
            if ("root".equals(viewId) || (root != null && viewId.equals(root.id))) {
                throw new IllegalArgumentException(
                        "Refusing to delete the root view '" + viewId + "' of " + xmlName);
            }
            ViewBean bean = findView(data, xmlName, viewId);
            if (bean == null) {
                return McpToolResult.error("not_found",
                        "View '" + viewId + "' does not exist in " + xmlName);
            }

            ArrayList<ViewBean> toRemove = data.b(xmlName, bean);
            ArrayList<ViewBean> all = data.d(xmlName);
            ArrayList<String> removedIds = new ArrayList<>();
            for (int i = all.size() - 1; i >= 0; i--) {
                ViewBean candidate = all.get(i);
                if (containsIdentity(toRemove, candidate)) {
                    all.remove(i);
                    removedIds.add(0, candidate.id);
                }
            }
            data.k();
            McpLog.add("INFO", "view_delete " + xmlName + "/" + viewId
                    + " (" + removedIds.size() + " views)");

            JsonArray removed = new JsonArray();
            for (String removedId : removedIds) {
                removed.add(removedId);
            }
            JsonObject result = new JsonObject();
            result.add("removed", removed);
            return McpToolResult.ok(result);
        }
    }

    private static JsonObject typeSchema() {
        JsonArray anyOf = new JsonArray();
        anyOf.add(JsonSchema.string("View type name, e.g. TextView"));
        anyOf.add(JsonSchema.integer("Numeric view type id"));
        JsonObject schema = new JsonObject();
        schema.addProperty("description", "View type: name (e.g. TextView) or numeric type id");
        schema.add("anyOf", anyOf);
        return schema;
    }

    /** Resolves a Java or XML file name to its project file entry. */
    private static ProjectFileBean resolveFile(String scId, String fileName) {
        hC files = jC.b(scId);
        ProjectFileBean file = files.b(fileName);
        if (file == null) {
            file = files.a(fileName);
        }
        if (file == null) {
            throw new IllegalArgumentException(
                    "Unknown view file '" + fileName + "' (expected a Java or XML file name)");
        }
        return file;
    }

    /**
     * Finds the layout root: the view with id {@code root}, else the first view
     * without a parent. Returns null when the file has no root bean.
     */
    private static ViewBean findRootView(eC data, String xmlName) {
        ArrayList<ViewBean> views = data.d(xmlName);
        for (ViewBean bean : views) {
            if ("root".equals(bean.id)) {
                return bean;
            }
        }
        for (ViewBean bean : views) {
            if (bean.parent == null || bean.parent.isEmpty()) {
                return bean;
            }
        }
        return null;
    }

    private static ViewBean findView(eC data, String xmlName, String viewId) {
        ViewBean bean = data.c(xmlName, viewId);
        if (bean != null) {
            return bean;
        }
        ViewBean root = findRootView(data, xmlName);
        return root != null && viewId.equals(root.id) ? root : null;
    }

    private static boolean containsIdentity(List<ViewBean> beans, ViewBean target) {
        for (ViewBean bean : beans) {
            if (bean == target) {
                return true;
            }
        }
        return false;
    }

    private static String generateId(eC data, String xmlName) {
        String base = "view" + System.currentTimeMillis();
        String candidate = base;
        int suffix = 2;
        while (findView(data, xmlName, candidate) != null) {
            candidate = base + "_" + suffix++;
        }
        return candidate;
    }

    private static void validateViewId(String id) {
        if (id.startsWith("_")) {
            throw new IllegalArgumentException(
                    "Invalid view id '" + id + "': ids starting with '_' are reserved");
        }
        if (!id.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            throw new IllegalArgumentException(
                    "Invalid view id '" + id + "': use letters, digits and underscores, "
                            + "starting with a letter or underscore");
        }
    }

    private ViewTools() {
    }
}
