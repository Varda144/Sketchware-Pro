package pro.sketchware.mcp.server.tools;

import com.besome.sketch.beans.ProjectFileBean;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import a.a.a.GB;
import a.a.a.eC;
import a.a.a.hC;
import a.a.a.iC;
import a.a.a.jC;
import a.a.a.lC;
import a.a.a.oB;
import a.a.a.uq;
import a.a.a.wq;
import mod.hey.studios.project.ProjectSettings;
import mod.hey.studios.util.ProjectFile;
import pro.sketchware.mcp.server.BaseTool;
import pro.sketchware.mcp.server.JsonSchema;
import pro.sketchware.mcp.server.McpLog;
import pro.sketchware.mcp.server.McpServerContext;
import pro.sketchware.mcp.server.McpTool;
import pro.sketchware.mcp.server.McpToolResult;
import pro.sketchware.mcp.server.ToolSupport;

/**
 * Project tools: list, inspect, create and update projects, manage the screens
 * (project files) registered for a project, and read project metadata files.
 *
 * <p>Project metadata is stored in {@code .sketchware/mysc/list/<sc_id>/project}
 * and managed through {@code lC}. The screen list is stored in
 * {@code .sketchware/data/<sc_id>/file} and managed through {@code hC}; the
 * same paths the design editor uses.</p>
 */
public final class ProjectTools {

    private static final Pattern SC_ID_PATTERN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]*");
    private static final Pattern PACKAGE_NAME_PATTERN = Pattern.compile(
            "[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+");
    private static final Pattern FILE_NAME_PATTERN = Pattern.compile("[a-z][a-z0-9_]*");

    private static final int MIN_FILE_NAME_LENGTH = 3;
    private static final int MAX_FILE_NAME_LENGTH = 100;
    private static final long MAX_READ_BYTES = 1024L * 1024L;

    private static final String FRAGMENT_SUFFIX = "_fragment";
    private static final String DIALOG_FRAGMENT_SUFFIX = "_dialog_fragment";
    private static final String BOTTOM_SHEET_SUFFIX = "_bottomdialog_fragment";

    private static final String[] THEME_COLOR_KEYS = {
            ProjectFile.COLOR_ACCENT,
            ProjectFile.COLOR_PRIMARY,
            ProjectFile.COLOR_PRIMARY_DARK,
            ProjectFile.COLOR_CONTROL_HIGHLIGHT,
            ProjectFile.COLOR_CONTROL_NORMAL
    };

    public static List<McpTool> tools() {
        List<McpTool> tools = new ArrayList<>();
        tools.add(new ProjectListTool());
        tools.add(new ProjectGetTool());
        tools.add(new ProjectCreateTool());
        tools.add(new ProjectUpdateTool());
        tools.add(new ProjectFileListTool());
        tools.add(new ProjectFileCreateTool());
        tools.add(new ProjectFileDeleteTool());
        tools.add(new ProjectFileReadTool());
        return tools;
    }

    private static final class ProjectListTool extends BaseTool {
        ProjectListTool() {
            super(new Builder("project_list",
                    "List every Sketchware project with its ID, package, names, version "
                            + "and creation date. Read-only."));
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            JsonArray projects = new JsonArray();
            for (HashMap<String, Object> project : lC.a()) {
                projects.add(summary(project));
            }
            JsonObject result = new JsonObject();
            result.add("projects", projects);
            result.addProperty("count", projects.size());
            return McpToolResult.ok(result);
        }
    }

    private static final class ProjectGetTool extends BaseTool {
        ProjectGetTool() {
            super(new Builder("project_get",
                    "Read one project's metadata and its registered screens "
                            + "(file name, type, Java/XML names). Read-only.")
                    .arg("sc_id", JsonSchema.string("Project ID"), null, true));
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = validateScId(requireString(args, "sc_id"));
            context.requireProject(scId);

            HashMap<String, Object> metadata = lC.b(scId);
            if (metadata == null) {
                throw new IllegalArgumentException("Unknown project '" + scId + "'");
            }

            JsonObject result = toMetadataJson(metadata);
            hC manager = readFileManager(scId);
            JsonArray files = new JsonArray();
            for (ProjectFileBean bean : manager.b()) {
                files.add(fileEntry(bean, false));
            }
            for (ProjectFileBean bean : manager.c()) {
                files.add(fileEntry(bean, false));
            }
            result.add("files", files);
            return McpToolResult.ok(result);
        }
    }

    private static final class ProjectCreateTool extends BaseTool {
        ProjectCreateTool() {
            super(new Builder("project_create",
                    "Create a new Sketchware project: writes project metadata, creates the "
                            + "project directory tree and applies the default project settings. "
                            + "Fails when the package name is already used.")
                    .arg("project_name", JsonSchema.string("Project (workspace) name"), null, true)
                    .arg("package_name", JsonSchema.string(
                            "Application package name, e.g. com.example.myapp"), null, true)
                    .arg("app_name", JsonSchema.string(
                            "Display name of the app (default: project_name)"), null, false)
                    .arg("sc_id", JsonSchema.string(
                            "Project ID to use (default: next free ID)"), null, false)
                    .mutating());
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String projectName = requireString(args, "project_name");
            String packageName = requireString(args, "package_name");
            String appName = optString(args, "app_name", projectName);
            String requestedId = optString(args, "sc_id", null);
            String scId = requestedId == null ? lC.b() : validateScId(requestedId.trim());

            if (!PACKAGE_NAME_PATTERN.matcher(packageName).matches()) {
                throw new IllegalArgumentException("Invalid package name '" + packageName
                        + "': expected at least two dot-separated segments such as com.example.app");
            }
            if (packageExists(packageName)) {
                throw new IllegalArgumentException(
                        "A project with package '" + packageName + "' already exists");
            }
            if (requestedId != null && lC.b(scId) != null) {
                throw new IllegalArgumentException("Project ID '" + scId + "' is already in use");
            }

            HashMap<String, Object> data = new HashMap<>();
            data.put("sc_id", scId);
            data.put("my_sc_pkg_name", packageName);
            data.put("my_ws_name", projectName);
            data.put("my_app_name", appName);
            data.put("my_sc_reg_dt", new SimpleDateFormat("yyyyMMddHHmmss", Locale.US)
                    .format(new Date()));
            data.put("custom_icon", false);
            data.put("isIconAdaptive", false);
            data.put("sc_ver_code", "1");
            data.put("sc_ver_name", "1.0");
            data.put("sketchware_ver", GB.d(context.requireContext()));
            for (String key : THEME_COLOR_KEYS) {
                data.put(key, ProjectFile.getDefaultColor(key));
            }

            lC.a(scId, data);
            if (lC.b(scId) == null) {
                throw new IllegalStateException(
                        "Failed to write project metadata for '" + scId + "'");
            }

            wq.a(context.requireContext(), scId);
            // A new project starts with an empty workspace, exactly like the UI flow.
            new oB().b(new File(wq.b(scId)));

            ProjectSettings settings = new ProjectSettings(scId);
            settings.setValue(ProjectSettings.SETTING_NEW_XML_COMMAND,
                    ProjectSettings.SETTING_GENERIC_VALUE_TRUE);
            settings.setValue(ProjectSettings.SETTING_ENABLE_VIEWBINDING,
                    ProjectSettings.SETTING_GENERIC_VALUE_TRUE);

            McpLog.add("INFO", "project_create " + scId + " (" + packageName + ")");

            JsonObject result = new JsonObject();
            result.addProperty("sc_id", scId);
            result.addProperty("package_name", packageName);
            result.addProperty("directory", context.projectDirectory(scId).getAbsolutePath());
            return McpToolResult.ok(result);
        }
    }

    private static final class ProjectUpdateTool extends BaseTool {
        ProjectUpdateTool() {
            super(new Builder("project_update",
                    "Update a project's name, app name or version. The package name and "
                            + "project ID can never be changed.")
                    .arg("sc_id", JsonSchema.string("Project ID"), null, true)
                    .arg("project_name", JsonSchema.string("New project (workspace) name"),
                            null, false)
                    .arg("app_name", JsonSchema.string("New app display name"), null, false)
                    .arg("version_code", JsonSchema.string("New version code"), null, false)
                    .arg("version_name", JsonSchema.string("New version name"), null, false)
                    .mutating());
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = validateScId(requireString(args, "sc_id"));
            context.requireProject(scId);

            HashMap<String, Object> metadata = lC.b(scId);
            if (metadata == null) {
                throw new IllegalArgumentException("Unknown project '" + scId + "'");
            }

            JsonArray updated = new JsonArray();
            merge(metadata, "my_ws_name", optString(args, "project_name", null),
                    "project_name", updated);
            merge(metadata, "my_app_name", optString(args, "app_name", null),
                    "app_name", updated);
            merge(metadata, "sc_ver_code", optString(args, "version_code", null),
                    "version_code", updated);
            merge(metadata, "sc_ver_name", optString(args, "version_name", null),
                    "version_name", updated);

            if (updated.size() == 0) {
                throw new IllegalArgumentException("Nothing to update: provide at least one of "
                        + "project_name, app_name, version_code, version_name");
            }

            lC.b(scId, metadata);
            McpLog.add("INFO", "project_update " + scId + ": " + updated);

            JsonObject result = new JsonObject();
            result.addProperty("sc_id", scId);
            result.add("updated", updated);
            return McpToolResult.ok(result);
        }
    }

    private static final class ProjectFileListTool extends BaseTool {
        ProjectFileListTool() {
            super(new Builder("project_file_list",
                    "List the screens and custom views registered for a project with their "
                            + "Java/XML/activity names, orientation and activity options. "
                            + "Read-only.")
                    .arg("sc_id", JsonSchema.string("Project ID"), null, true));
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = validateScId(requireString(args, "sc_id"));
            context.requireProject(scId);

            hC manager = readFileManager(scId);
            JsonArray files = new JsonArray();
            for (ProjectFileBean bean : manager.b()) {
                files.add(fileEntry(bean, true));
            }
            for (ProjectFileBean bean : manager.c()) {
                files.add(fileEntry(bean, true));
            }

            JsonObject result = new JsonObject();
            result.addProperty("sc_id", scId);
            result.add("files", files);
            result.addProperty("count", files.size());
            return McpToolResult.ok(result);
        }
    }

    private static final class ProjectFileCreateTool extends BaseTool {
        ProjectFileCreateTool() {
            super(new Builder("project_file_create",
                    "Register a new screen/custom view in a project and persist the project "
                            + "file list. Activity-based types (activity, fragment, sheet, "
                            + "dialog_fragment) are stored as activity files with the app's "
                            + "conventional suffixes (_fragment, _bottomdialog_fragment, "
                            + "_dialog_fragment), matching AddViewActivity. A drawer file is "
                            + "also created when the activity enables the drawer option. "
                            + "Default layout content is generated when the screen is opened "
                            + "in the design editor.")
                    .arg("sc_id", JsonSchema.string("Project ID"), null, true)
                    .arg("name", JsonSchema.string(
                            "Screen name (lowercase letter start, letters/digits/underscore)"),
                            null, true)
                    .arg("file_type", JsonSchema.stringEnum("Kind of file to create",
                            "activity", "fragment", "custom_view", "drawer", "sheet",
                            "dialog_fragment"), null, true)
                    .arg("orientation", JsonSchema.integer(
                            "Screen orientation: 0 portrait, 1 landscape, 2 both "
                                    + "(default: the app's constructor default)"), null, false)
                    .arg("options", JsonSchema.integer(
                            "Activity option bitmask (1 toolbar, 2 fullscreen, 4 drawer, "
                                    + "8 FAB); only for activity-based files"), null, false)
                    .mutating());
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = validateScId(requireString(args, "sc_id"));
            context.requireProject(scId);

            String name = requireString(args, "name");
            String typeArg = requireString(args, "file_type").toLowerCase(Locale.US);
            validateFileName(name);

            int orientation = optInt(args, "orientation", -1);
            if (orientation != -1 && (orientation < 0 || orientation > 2)) {
                throw new IllegalArgumentException(
                        "Argument 'orientation' must be 0 (portrait), 1 (landscape) or 2 (both)");
            }
            boolean hasOptions = args.has("options") && !args.get("options").isJsonNull();
            int options = optInt(args, "options", 0);

            int fileType = ProjectFileBean.PROJECT_FILE_TYPE_ACTIVITY;
            String fileName = name;
            switch (typeArg) {
                case "activity" -> {
                    // file name used as-is
                }
                case "fragment" -> {
                    if (!fileName.endsWith(FRAGMENT_SUFFIX)) {
                        fileName += FRAGMENT_SUFFIX;
                    }
                }
                case "dialog_fragment" -> {
                    if (!fileName.endsWith(DIALOG_FRAGMENT_SUFFIX)) {
                        fileName += DIALOG_FRAGMENT_SUFFIX;
                    }
                }
                case "sheet" -> {
                    if (!fileName.endsWith(BOTTOM_SHEET_SUFFIX)) {
                        fileName += BOTTOM_SHEET_SUFFIX;
                    }
                }
                case "custom_view" -> fileType = ProjectFileBean.PROJECT_FILE_TYPE_CUSTOM_VIEW;
                case "drawer" -> fileType = ProjectFileBean.PROJECT_FILE_TYPE_DRAWER;
                default -> throw new IllegalArgumentException("Unknown file_type '" + typeArg
                        + "': expected activity, fragment, custom_view, drawer, sheet or "
                        + "dialog_fragment");
            }

            hC manager = jC.b(scId);
            if (fileExists(manager, fileName)) {
                throw new IllegalArgumentException(
                        "A screen named '" + fileName + "' already exists");
            }

            ProjectFileBean bean = new ProjectFileBean(fileType, fileName);
            if (fileType == ProjectFileBean.PROJECT_FILE_TYPE_ACTIVITY) {
                if (hasOptions) {
                    if ((options & ~ProjectFileBean.OPTION_ACTIVITY_MASK) != 0) {
                        throw new IllegalArgumentException("Argument 'options' must be a "
                                + "combination of 1 (toolbar), 2 (fullscreen), 4 (drawer) "
                                + "and 8 (FAB)");
                    }
                    bean.options = options;
                }
            } else if (hasOptions) {
                throw new IllegalArgumentException(
                        "Argument 'options' only applies to activity-based files");
            }
            if (orientation != -1) {
                bean.orientation = orientation;
            }

            manager.a(bean);

            String drawerFile = null;
            if (fileType == ProjectFileBean.PROJECT_FILE_TYPE_ACTIVITY
                    && bean.hasActivityOption(ProjectFileBean.OPTION_ACTIVITY_DRAWER)) {
                drawerFile = ProjectFileBean.getDrawerName(fileName);
                if (!fileExists(manager, drawerFile)) {
                    manager.a(new ProjectFileBean(
                            ProjectFileBean.PROJECT_FILE_TYPE_DRAWER, drawerFile));
                }
            }

            if (fileType == ProjectFileBean.PROJECT_FILE_TYPE_ACTIVITY
                    && (bean.hasActivityOption(ProjectFileBean.OPTION_ACTIVITY_DRAWER)
                    || bean.hasActivityOption(ProjectFileBean.OPTION_ACTIVITY_FAB))) {
                iC libraries = jC.c(scId);
                libraries.c().useYn = "Y";
                libraries.l();
            }

            manager.j();
            // Persists the file list to .sketchware/data/<sc_id>/file and removes
            // the stale backup copy, the same final state the design editor saves.
            manager.m();

            eC projectData = jC.a(scId);
            projectData.a(manager);
            projectData.j();

            McpLog.add("INFO", "project_file_create " + scId + ": " + fileName);

            JsonObject result = new JsonObject();
            result.addProperty("sc_id", scId);
            result.addProperty("fileName", bean.fileName);
            result.addProperty("fileType", bean.fileType);
            result.addProperty("xmlName", bean.getXmlName());
            result.addProperty("javaName", bean.getJavaName());
            if (drawerFile != null) {
                result.addProperty("drawerFile", drawerFile);
            }
            return McpToolResult.ok(result);
        }
    }

    private static final class ProjectFileDeleteTool extends BaseTool {
        ProjectFileDeleteTool() {
            super(new Builder("project_file_delete",
                    "Delete a screen or custom view from a project and persist the project "
                            + "file list. Accepts a file name, XML name or Java name. The main "
                            + "activity and the last remaining activity cannot be deleted.")
                    .arg("sc_id", JsonSchema.string("Project ID"), null, true)
                    .arg("file_name", JsonSchema.string(
                            "File name, XML name (e.g. login.xml) or Java name "
                                    + "(e.g. LoginActivity.java)"), null, true)
                    .mutating());
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = validateScId(requireString(args, "sc_id"));
            context.requireProject(scId);

            String name = requireString(args, "file_name");
            hC manager = jC.b(scId);
            ProjectFileBean bean = findFile(manager, name);
            if (bean == null) {
                throw new IllegalArgumentException("Unknown screen or custom view '" + name + "'");
            }

            if (bean.fileType == ProjectFileBean.PROJECT_FILE_TYPE_ACTIVITY) {
                if ("main".equals(bean.fileName)) {
                    throw new IllegalArgumentException("The main activity cannot be deleted");
                }
                if (countActivities(manager) <= 1) {
                    throw new IllegalArgumentException(
                            "Cannot delete the last activity of a project");
                }
                if (bean.hasActivityOption(ProjectFileBean.OPTION_ACTIVITY_DRAWER)) {
                    manager.b(ProjectFileBean.PROJECT_FILE_TYPE_DRAWER,
                            ProjectFileBean.getDrawerName(bean.fileName));
                }
            }

            manager.b(bean.fileType, bean.fileName);
            // Belt and braces: make sure the bean is gone from either list even if
            // its stored type does not match the list it lives in.
            manager.b().remove(bean);
            manager.c().remove(bean);

            manager.j();
            manager.m();

            eC projectData = jC.a(scId);
            projectData.a(manager);
            projectData.j();

            McpLog.add("INFO", "project_file_delete " + scId + ": " + bean.fileName);

            JsonObject result = new JsonObject();
            result.addProperty("sc_id", scId);
            result.addProperty("deleted", bean.fileName);
            result.addProperty("fileType", bean.fileType);
            return McpToolResult.ok(result);
        }
    }

    private static final class ProjectFileReadTool extends BaseTool {
        ProjectFileReadTool() {
            super(new Builder("project_file_read",
                    "Read a text file inside the project directory "
                            + "(.sketchware/mysc/<sc_id>) by relative path. Files larger "
                            + "than 1 MB are rejected. Read-only.")
                    .arg("sc_id", JsonSchema.string("Project ID"), null, true)
                    .arg("path", JsonSchema.string(
                            "Path relative to the project directory, e.g. project"), null, true));
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) throws Exception {
            String scId = validateScId(requireString(args, "sc_id"));
            context.requireProject(scId);
            String path = requireString(args, "path");

            File root = context.projectDirectory(scId);
            File file;
            try {
                file = ToolSupport.resolveInside(root, path);
            } catch (IOException e) {
                throw new IllegalArgumentException(e.getMessage());
            }
            if (!file.isFile()) {
                throw new IllegalArgumentException("File not found: " + path);
            }
            if (file.length() > MAX_READ_BYTES) {
                throw new IllegalArgumentException("File is larger than 1 MB ("
                        + file.length() + " bytes)");
            }

            String content;
            try {
                content = ToolSupport.readText(file);
            } catch (IOException e) {
                throw new IllegalArgumentException(
                        "Unable to read '" + path + "': " + e.getMessage());
            }

            JsonObject result = new JsonObject();
            result.addProperty("path", root.toURI().relativize(file.toURI()).getPath());
            result.addProperty("size", file.length());
            result.addProperty("content", content);
            return McpToolResult.ok(result);
        }
    }

    /**
     * Loads the persisted screen list without touching the shared {@code jC}
     * singletons, so read-only tools cannot discard another project's unsaved
     * in-memory state.
     */
    private static hC readFileManager(String scId) {
        hC manager = new hC(scId);
        if (manager.g()) {
            manager.h();
        } else {
            manager.i();
        }
        return manager;
    }

    private static JsonObject summary(Map<String, Object> project) {
        JsonObject entry = new JsonObject();
        addValue(entry, "sc_id", project.get("sc_id"));
        addValue(entry, "package_name", project.get("my_sc_pkg_name"));
        addValue(entry, "project_name", project.get("my_ws_name"));
        addValue(entry, "app_name", project.get("my_app_name"));
        addValue(entry, "version_code", project.get("sc_ver_code"));
        addValue(entry, "version_name", project.get("sc_ver_name"));
        addValue(entry, "created_at", project.get("my_sc_reg_dt"));
        addValue(entry, "custom_icon", project.get("custom_icon"));
        return entry;
    }

    private static void addValue(JsonObject target, String name, Object value) {
        if (value == null) {
            target.addProperty(name, "");
        } else if (value instanceof Boolean) {
            target.addProperty(name, (Boolean) value);
        } else if (value instanceof Number) {
            target.addProperty(name, (Number) value);
        } else {
            target.addProperty(name, String.valueOf(value));
        }
    }

    private static JsonObject toMetadataJson(Map<String, Object> metadata) {
        JsonObject result = new JsonObject();
        for (Map.Entry<String, Object> entry : metadata.entrySet()) {
            result.add(entry.getKey(), ToolSupport.gson().toJsonTree(entry.getValue()));
        }
        return result;
    }

    private static JsonObject fileEntry(ProjectFileBean bean, boolean detailed) {
        JsonObject entry = new JsonObject();
        entry.addProperty("fileName", bean.fileName);
        entry.addProperty("fileType", bean.fileType);
        entry.addProperty("javaName", bean.getJavaName());
        entry.addProperty("xmlName", bean.getXmlName());
        if (detailed) {
            entry.addProperty("activityName", bean.getActivityName());
            entry.addProperty("orientation", bean.orientation);
            entry.addProperty("options", bean.options);
        }
        return entry;
    }

    private static void merge(Map<String, Object> metadata, String key, String value,
                              String label, JsonArray updated) {
        if (value == null) {
            return;
        }
        metadata.put(key, value);
        updated.add(label);
    }

    private static boolean packageExists(String packageName) {
        if (lC.a(packageName) != null) {
            return true;
        }
        for (HashMap<String, Object> project : lC.a()) {
            Object existing = project.get("my_sc_pkg_name");
            if (existing != null && packageName.equals(String.valueOf(existing))) {
                return true;
            }
        }
        return false;
    }

    private static boolean fileExists(hC manager, String fileName) {
        for (ProjectFileBean bean : manager.b()) {
            if (fileName.equals(bean.fileName)) {
                return true;
            }
        }
        for (ProjectFileBean bean : manager.c()) {
            if (fileName.equals(bean.fileName)) {
                return true;
            }
        }
        return false;
    }

    private static ProjectFileBean findFile(hC manager, String name) {
        List<ProjectFileBean> all = new ArrayList<>();
        all.addAll(manager.b());
        all.addAll(manager.c());

        for (ProjectFileBean bean : all) {
            if (name.equals(bean.fileName)) {
                return bean;
            }
        }
        String xmlName = name.endsWith(".xml") ? name : name + ".xml";
        String javaName = name.endsWith(".java") ? name : name + ".java";
        for (ProjectFileBean bean : all) {
            if (xmlName.equals(bean.getXmlName()) || javaName.equals(bean.getJavaName())) {
                return bean;
            }
        }
        return null;
    }

    private static int countActivities(hC manager) {
        int count = 0;
        for (ProjectFileBean bean : manager.b()) {
            if (bean.fileType == ProjectFileBean.PROJECT_FILE_TYPE_ACTIVITY) {
                count++;
            }
        }
        return count;
    }

    private static String validateScId(String scId) {
        String trimmed = scId == null ? "" : scId.trim();
        if (!SC_ID_PATTERN.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("Invalid sc_id '" + scId + "'");
        }
        return trimmed;
    }

    private static void validateFileName(String name) {
        if (name.length() < MIN_FILE_NAME_LENGTH || name.length() > MAX_FILE_NAME_LENGTH) {
            throw new IllegalArgumentException("Screen name must be between "
                    + MIN_FILE_NAME_LENGTH + " and " + MAX_FILE_NAME_LENGTH + " characters");
        }
        if (!FILE_NAME_PATTERN.matcher(name).matches()) {
            throw new IllegalArgumentException("Screen name must start with a lowercase letter "
                    + "and contain only lowercase letters, digits and '_'");
        }
        if ("main".equals(name)) {
            throw new IllegalArgumentException("'main' is reserved for the main activity");
        }
        if (Arrays.asList(uq.b).contains(name)) {
            throw new IllegalArgumentException("'" + name + "' is a reserved keyword");
        }
    }

    private ProjectTools() {
    }
}
