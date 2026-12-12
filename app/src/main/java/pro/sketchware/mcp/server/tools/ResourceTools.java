package pro.sketchware.mcp.server.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import mod.agus.jcoderz.editor.manage.permission.ListPermission;
import pro.sketchware.mcp.server.BaseTool;
import pro.sketchware.mcp.server.JsonSchema;
import pro.sketchware.mcp.server.McpLog;
import pro.sketchware.mcp.server.McpServerContext;
import pro.sketchware.mcp.server.McpTool;
import pro.sketchware.mcp.server.McpToolResult;
import pro.sketchware.mcp.server.ToolSupport;
import pro.sketchware.utility.FilePathUtil;
import pro.sketchware.utility.FileResConfig;
import pro.sketchware.utility.FileUtil;

/**
 * Resource tools: list, import and delete files under the project resource
 * folder, and read or replace the project's Android permission list.
 *
 * <p>The resource folder is {@code .sketchware/data/<sc_id>/files/resource},
 * the same tree the resource compiler feeds into aapt2 at build time. Files
 * added here are picked up on the next project load or build; the legacy
 * {@code kC} index only tracks design-editor assets (images, sounds, fonts)
 * stored under {@code .sketchware/resources}, not this tree.</p>
 */
public final class ResourceTools {

    private static final long MAX_IMPORT_BYTES = 8L * 1024L * 1024L;
    private static final int MAX_LIST_DEPTH = 3;

    /** Resource groups reported by {@code resource_list}. */
    private static final String[] TYPES = {"image", "sound", "font", "layout", "values", "other"};

    private static final Pattern RES_NAME = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_.-]*");
    private static final Pattern ANDROID_PERMISSION = Pattern.compile("android\\.permission\\.[A-Z_]+");
    private static final Pattern GENERIC_PERMISSION = Pattern.compile("[A-Za-z0-9_.]+");
    private static final int MAX_PERMISSION_LENGTH = 256;

    public static List<McpTool> tools() {
        List<McpTool> tools = new ArrayList<>();
        tools.add(new ResourceListTool());
        tools.add(new ResourceImportTool());
        tools.add(new ResourceDeleteTool());
        tools.add(new PermissionListTool());
        tools.add(new PermissionSetTool());
        return tools;
    }

    private static File resourceRoot(String scId) {
        return new File(new FilePathUtil().getPathResource(scId));
    }

    private static final class ResourceListTool extends BaseTool {
        ResourceListTool() {
            super(new Builder("resource_list",
                    "List files under the project resource folder "
                            + "(.sketchware/data/<sc_id>/files/resource) up to three levels deep, "
                            + "with type, size and modification time. Read-only.")
                    .arg("sc_id", JsonSchema.string("Project ID"), null, true)
                    .arg("type", JsonSchema.stringEnum(
                            "Optional filter: image, sound, font, layout, values or all (default all)",
                            "image", "sound", "font", "layout", "values", "all"), null, false));
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) throws Exception {
            String scId = requireString(args, "sc_id");
            context.requireProject(scId);

            String filter = optString(args, "type", "all").trim().toLowerCase(Locale.US);
            if (!filter.equals("all") && !isKnownType(filter)) {
                return McpToolResult.error("invalid_arguments",
                        "Unknown resource type '" + filter + "'");
            }

            File root = resourceRoot(scId);
            JsonObject counts = new JsonObject();
            for (String type : TYPES) {
                counts.addProperty(type, 0);
            }
            JsonArray entries = new JsonArray();
            int total = 0;

            if (root.isDirectory()) {
                JsonArray listing = ToolSupport.listFiles(root, MAX_LIST_DEPTH);
                for (JsonElement element : listing) {
                    JsonObject item = element.getAsJsonObject();
                    if (item.get("directory").getAsBoolean()) {
                        continue;
                    }
                    String name = item.get("name").getAsString();
                    if (name.startsWith(".")) {
                        continue;
                    }
                    String relativePath = item.get("path").getAsString();
                    String type = classify(relativePath, name);
                    counts.addProperty(type, counts.get(type).getAsInt() + 1);
                    total++;
                    if (!filter.equals("all") && !filter.equals(type)) {
                        continue;
                    }
                    JsonObject entry = new JsonObject();
                    entry.addProperty("name", name);
                    entry.addProperty("path", relativePath);
                    entry.addProperty("type", type);
                    entry.addProperty("size", item.get("size").getAsLong());
                    entry.addProperty("modified", item.get("modified").getAsLong());
                    entries.add(entry);
                }
            }
            counts.addProperty("total", total);

            JsonObject result = new JsonObject();
            result.addProperty("root", root.getAbsolutePath());
            result.addProperty("exists", root.isDirectory());
            result.addProperty("type", filter);
            result.add("entries", entries);
            result.addProperty("returned", entries.size());
            result.add("counts", counts);
            return McpToolResult.ok(result);
        }
    }

    private static final class ResourceImportTool extends BaseTool {
        ResourceImportTool() {
            super(new Builder("resource_import",
                    "Copy one file (max 8 MB) into the project resource folder. The extension is "
                            + "validated against the resource type and a unique name is chosen "
                            + "unless overwrite is true.")
                    .arg("sc_id", JsonSchema.string("Project ID"), null, true)
                    .arg("source_path", JsonSchema.string("Absolute path of the file to import"), null, true)
                    .arg("res_type", JsonSchema.stringEnum("Resource type",
                            "image", "sound", "font", "raw", "layout"), null, true)
                    .arg("res_name", JsonSchema.string(
                            "Destination resource name without extension (default: source file name)"),
                            null, false)
                    .arg("overwrite", JsonSchema.bool(
                            "Replace an existing file with the same name (default false)"),
                            null, false)
                    .mutating());
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) throws Exception {
            String scId = requireString(args, "sc_id");
            context.requireProject(scId);
            String sourcePath = requireString(args, "source_path");
            String resType = requireString(args, "res_type").trim().toLowerCase(Locale.US);
            boolean overwrite = optBoolean(args, "overwrite", false);

            if (!isImportType(resType)) {
                return McpToolResult.error("invalid_arguments",
                        "res_type must be one of image, sound, font, raw, layout");
            }

            File source = new File(sourcePath);
            if (!source.isAbsolute()) {
                return McpToolResult.error("invalid_arguments",
                        "source_path must be an absolute path");
            }
            if (!source.isFile() || !source.canRead()) {
                return McpToolResult.error("not_found",
                        "Source file is missing or unreadable: " + sourcePath);
            }
            if (source.length() > MAX_IMPORT_BYTES) {
                return McpToolResult.error("invalid_arguments",
                        "Source file is larger than 8 MB (" + source.length() + " bytes)");
            }

            String extension = extensionOf(source.getName());
            if (!isExtensionAllowed(resType, extension)) {
                return McpToolResult.error("invalid_arguments",
                        "Extension '" + extension + "' is not allowed for resource type '"
                                + resType + "'");
            }

            String baseName = optString(args, "res_name", source.getName()).trim();
            if (!extension.isEmpty()
                    && baseName.toLowerCase(Locale.US).endsWith("." + extension)) {
                baseName = baseName.substring(0, baseName.length() - extension.length() - 1);
            }
            if (!RES_NAME.matcher(baseName).matches()) {
                return McpToolResult.error("invalid_arguments",
                        "res_name may only contain letters, digits, '_', '-' and '.' "
                                + "and must start with a letter, digit or '_'");
            }

            File root = resourceRoot(scId);
            File folder = new File(root, folderFor(resType));
            if (!folder.isDirectory() && !folder.mkdirs()) {
                return McpToolResult.error("tool_failed",
                        "Unable to create " + folder.getAbsolutePath());
            }

            String suffix = extension.isEmpty() ? "" : "." + extension;
            String finalBase = baseName;
            File destination = new File(folder, finalBase + suffix);
            boolean overwritten = false;
            if (destination.exists()) {
                if (overwrite) {
                    if (destination.isDirectory()) {
                        return McpToolResult.error("tool_failed",
                                "Destination is a directory: " + destination.getAbsolutePath());
                    }
                    overwritten = true;
                } else {
                    int index = 2;
                    while (destination.exists() && index <= 999) {
                        finalBase = baseName + "_" + index;
                        destination = new File(folder, finalBase + suffix);
                        index++;
                    }
                    if (destination.exists()) {
                        return McpToolResult.error("tool_failed",
                                "Unable to find a free file name for '" + baseName + "'");
                    }
                }
            }

            boolean existed = destination.exists();
            long copied;
            try {
                copied = copy(source, destination);
            } catch (IOException e) {
                if (!existed) {
                    //noinspection ResultOfMethodCallIgnored
                    destination.delete();
                }
                return McpToolResult.error("tool_failed", "Copy failed: " + e.getMessage());
            }

            String relativePath = relativePath(root, destination);
            McpLog.add("INFO", "resource_import " + scId + ": " + source.getName()
                    + " -> " + relativePath);

            JsonObject result = new JsonObject();
            result.addProperty("path", relativePath);
            result.addProperty("absolutePath", destination.getAbsolutePath());
            result.addProperty("res_name", finalBase);
            result.addProperty("res_type", resType);
            result.addProperty("size", copied);
            result.addProperty("overwritten", overwritten);
            result.addProperty("source", source.getAbsolutePath());
            result.addProperty("note",
                    "The resource index is refreshed on the next project load or build.");
            return McpToolResult.ok(result);
        }
    }

    private static final class ResourceDeleteTool extends BaseTool {
        ResourceDeleteTool() {
            super(new Builder("resource_delete",
                    "Delete a single file inside the project resource folder. "
                            + "Paths are relative to .sketchware/data/<sc_id>/files/resource; "
                            + "directories are refused.")
                    .arg("sc_id", JsonSchema.string("Project ID"), null, true)
                    .arg("path", JsonSchema.string(
                            "File path relative to the resource root, e.g. drawable/icon.png"),
                            null, true)
                    .mutating());
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) throws Exception {
            String scId = requireString(args, "sc_id");
            context.requireProject(scId);
            String relativePath = requireString(args, "path");

            File root = resourceRoot(scId);
            File target;
            try {
                target = ToolSupport.resolveInside(root, relativePath);
            } catch (IOException e) {
                return McpToolResult.error("invalid_arguments", e.getMessage());
            }
            if (!target.exists()) {
                return McpToolResult.error("not_found", "No such resource: " + relativePath);
            }
            if (target.isDirectory()) {
                return McpToolResult.error("invalid_arguments",
                        "Refusing to delete a directory: " + relativePath);
            }
            if (!target.delete()) {
                return McpToolResult.error("tool_failed", "Unable to delete " + relativePath);
            }

            McpLog.add("INFO", "resource_delete " + scId + ": " + relativePath);

            JsonObject result = new JsonObject();
            result.addProperty("path", relativePath);
            result.addProperty("deleted", true);
            result.addProperty("note",
                    "The resource index is refreshed on the next project load or build.");
            return McpToolResult.ok(result);
        }
    }

    private static final class PermissionListTool extends BaseTool {
        PermissionListTool() {
            super(new Builder("permission_list",
                    "List the Android permissions declared for the project and flag which ones "
                            + "belong to the known permission catalogue.")
                    .arg("sc_id", JsonSchema.string("Project ID"), null, true));
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = requireString(args, "sc_id");
            context.requireProject(scId);

            ArrayList<String> stored = new FileResConfig(scId).getPermissionList();
            Set<String> known = new HashSet<>(ListPermission.getPermissions());

            JsonArray permissions = new JsonArray();
            for (String permission : stored) {
                if (permission == null || permission.trim().isEmpty()) {
                    continue;
                }
                JsonObject entry = new JsonObject();
                entry.addProperty("name", permission);
                entry.addProperty("known", known.contains(permission));
                permissions.add(entry);
            }

            JsonObject result = new JsonObject();
            result.add("permissions", permissions);
            result.addProperty("count", permissions.size());
            result.addProperty("path", new FilePathUtil().getPathPermission(scId));
            return McpToolResult.ok(result);
        }
    }

    private static final class PermissionSetTool extends BaseTool {
        PermissionSetTool() {
            super(new Builder("permission_set",
                    "Replace the project's permission list with the given permissions after "
                            + "validating and de-duplicating them.")
                    .arg("sc_id", JsonSchema.string("Project ID"), null, true)
                    .arg("permissions", JsonSchema.array("Android permission names",
                            JsonSchema.string("Permission name")), null, true)
                    .mutating());
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) throws Exception {
            String scId = requireString(args, "sc_id");
            context.requireProject(scId);
            JsonArray requested = requireArray(args, "permissions");

            Set<String> unique = new LinkedHashSet<>();
            for (JsonElement element : requested) {
                if (element == null || !element.isJsonPrimitive()
                        || !element.getAsJsonPrimitive().isString()) {
                    return McpToolResult.error("invalid_arguments",
                            "permissions must contain only strings");
                }
                String permission = element.getAsString().trim();
                if (!isValidPermission(permission)) {
                    return McpToolResult.error("invalid_arguments",
                            "Invalid permission name: '" + permission + "'");
                }
                unique.add(permission);
            }

            List<String> saved = new ArrayList<>(unique);
            String path = new FilePathUtil().getPathPermission(scId);
            FileUtil.writeFile(path, ToolSupport.gson().toJson(saved));
            McpLog.add("INFO", "permission_set " + scId + ": saved "
                    + saved.size() + " permission(s)");

            JsonArray array = new JsonArray();
            for (String permission : saved) {
                array.add(permission);
            }
            JsonObject result = new JsonObject();
            result.add("permissions", array);
            result.addProperty("count", saved.size());
            result.addProperty("path", path);
            return McpToolResult.ok(result);
        }
    }

    private static boolean isKnownType(String type) {
        for (String known : TYPES) {
            if (known.equals(type)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isImportType(String type) {
        return type.equals("image") || type.equals("sound") || type.equals("font")
                || type.equals("raw") || type.equals("layout");
    }

    private static String folderFor(String resType) {
        switch (resType) {
            case "image":
                return "drawable";
            case "font":
                return "font";
            case "layout":
                return "layout";
            case "sound":
            case "raw":
            default:
                return "raw";
        }
    }

    private static boolean isExtensionAllowed(String resType, String extension) {
        switch (resType) {
            case "image":
                return extension.equals("png") || extension.equals("jpg")
                        || extension.equals("jpeg") || extension.equals("webp")
                        || extension.equals("gif") || extension.equals("svg")
                        || extension.equals("xml");
            case "sound":
                return extension.equals("mp3") || extension.equals("ogg")
                        || extension.equals("wav") || extension.equals("m4a");
            case "font":
                return extension.equals("ttf") || extension.equals("otf");
            case "layout":
                return extension.equals("xml");
            case "raw":
                return true;
            default:
                return false;
        }
    }

    /** Groups a resource file by its top-level folder, falling back to its extension. */
    private static String classify(String relativePath, String fileName) {
        String lower = relativePath.toLowerCase(Locale.US);
        int slash = lower.indexOf('/');
        String folder = slash > 0 ? lower.substring(0, slash) : "";
        if (folder.startsWith("drawable") || folder.startsWith("mipmap")) {
            return "image";
        }
        if (folder.startsWith("layout")) {
            return "layout";
        }
        if (folder.startsWith("values")) {
            return "values";
        }
        if (folder.startsWith("font")) {
            return "font";
        }
        if (folder.startsWith("raw")) {
            return "sound";
        }
        switch (extensionOf(fileName)) {
            case "png":
            case "jpg":
            case "jpeg":
            case "webp":
            case "gif":
            case "svg":
                return "image";
            case "mp3":
            case "ogg":
            case "wav":
            case "m4a":
                return "sound";
            case "ttf":
            case "otf":
                return "font";
            default:
                return "other";
        }
    }

    private static String extensionOf(String fileName) {
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return "";
        }
        return fileName.substring(dot + 1).toLowerCase(Locale.US);
    }

    private static boolean isValidPermission(String permission) {
        if (permission == null || permission.isEmpty()
                || permission.length() > MAX_PERMISSION_LENGTH) {
            return false;
        }
        if (permission.startsWith("android.permission.")) {
            return ANDROID_PERMISSION.matcher(permission).matches();
        }
        return GENERIC_PERMISSION.matcher(permission).matches();
    }

    private static String relativePath(File root, File file) {
        return root.toURI().relativize(file.toURI()).getPath();
    }

    /** Streams bytes so binary resources are copied unchanged. */
    private static long copy(File source, File destination) throws IOException {
        File parent = destination.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("Unable to create directory " + parent.getAbsolutePath());
        }
        long total = 0;
        try (FileInputStream input = new FileInputStream(source);
             FileOutputStream output = new FileOutputStream(destination)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
                total += read;
            }
            output.flush();
        }
        return total;
    }

    private ResourceTools() {
    }
}
