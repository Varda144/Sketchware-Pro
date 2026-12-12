package pro.sketchware.mcp.server.tools;

import com.besome.sketch.beans.AdTestDeviceBean;
import com.besome.sketch.beans.AdUnitBean;
import com.besome.sketch.beans.ProjectLibraryBean;
import com.besome.sketch.editor.manage.library.material3.Material3LibraryManager;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import a.a.a.iC;
import a.a.a.jC;
import mod.jbk.build.BuiltInLibraries;
import mod.jbk.editor.manage.library.ExcludeBuiltInLibrariesActivity;
import pro.sketchware.mcp.server.BaseTool;
import pro.sketchware.mcp.server.JsonSchema;
import pro.sketchware.mcp.server.McpServerContext;
import pro.sketchware.mcp.server.McpTool;
import pro.sketchware.mcp.server.McpToolResult;
import pro.sketchware.mcp.server.ToolSupport;
import pro.sketchware.utility.FileUtil;

/**
 * Tools that expose and edit a project's library settings (AppCompat, Firebase,
 * AdMob, Google Maps and Material3).
 *
 * <p>The library beans live in {@code iC}, which is obtained from
 * {@code jC.c(scId)}. Getter/setter letters are not intuitive, so the verified
 * mapping is centralised in {@link #beanFor(iC, String)} and
 * {@link #saveBean(iC, String, ProjectLibraryBean)}:</p>
 * <ul>
 *     <li>AppCompat: {@code iC.c()} / {@code iC.b(bean)}</li>
 *     <li>Firebase: {@code iC.d()} / {@code iC.c(bean)}</li>
 *     <li>AdMob: {@code iC.b()} / {@code iC.a(bean)}</li>
 *     <li>Google Maps: {@code iC.e()} / {@code iC.d(bean)}</li>
 * </ul>
 */
public final class LibraryTools {

    private static final String APPCOMPAT = "appcompat";
    private static final String FIREBASE = "firebase";
    private static final String ADMOB = "admob";
    private static final String GOOGLE_MAPS = "google_maps";
    private static final String MATERIAL = "material";

    public static List<McpTool> tools() {
        List<McpTool> tools = new ArrayList<>();
        tools.add(new LibraryListTool());
        tools.add(new LibrarySetTool());
        tools.add(new Material3GetTool());
        tools.add(new LibraryDependenciesTool());
        return tools;
    }

    private static final class LibraryListTool extends BaseTool {
        LibraryListTool() {
            super(new Builder("library_list",
                    "List the project's library slots (AppCompat, Firebase, AdMob, Google Maps) with "
                            + "their enabled state, IDs, data and Material3 configuration.")
                    .arg("sc_id", JsonSchema.string("Project ID"), null, true));
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = requireString(args, "sc_id");
            context.requireProject(scId);

            iC libraries = jC.c(scId);
            Material3LibraryManager material3 = new Material3LibraryManager(context.requireContext(), scId);

            JsonArray array = new JsonArray();
            array.add(libraryJson(APPCOMPAT, libraries.c(), material3));
            array.add(libraryJson(FIREBASE, libraries.d(), material3));
            array.add(libraryJson(ADMOB, libraries.b(), material3));
            array.add(libraryJson(GOOGLE_MAPS, libraries.e(), material3));

            JsonObject result = new JsonObject();
            result.addProperty("sc_id", scId);
            result.add("libraries", array);
            return McpToolResult.ok(result);
        }
    }

    private static final class LibrarySetTool extends BaseTool {
        LibrarySetTool() {
            super(new Builder("library_set",
                    "Enable or disable a library slot and optionally set its app ID, data or other "
                            + "string fields. For 'material', toggles the Material3 configuration stored "
                            + "inside the AppCompat library bean.")
                    .arg("sc_id", JsonSchema.string("Project ID"), null, true)
                    .arg("library", JsonSchema.stringEnum("Library slot to change",
                            APPCOMPAT, FIREBASE, ADMOB, GOOGLE_MAPS, MATERIAL), null, true)
                    .arg("enabled", JsonSchema.bool("Whether the library is enabled"), null, true)
                    .arg("app_id", JsonSchema.string("Optional application ID (App ID) for the library"), null, false)
                    .arg("data", JsonSchema.string("Optional library data (API key, database URL, ...)"), null, false)
                    .arg("fields", JsonSchema.objectSchema(
                            "Optional map of string fields to set: app_id, data, reserved1, reserved2, reserved3"),
                            null, false)
                    .mutating());
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = requireString(args, "sc_id");
            context.requireProject(scId);
            String library = requireString(args, "library");
            boolean enabled = requireBoolean(args, "enabled");
            String appId = optString(args, "app_id", null);
            String data = optString(args, "data", null);
            JsonObject fields = optObject(args, "fields");

            iC libraries = jC.c(scId);
            ProjectLibraryBean bean = beanFor(libraries, library);
            if (bean == null) {
                throw new IllegalArgumentException("Unknown library '" + library
                        + "'. Expected one of: appcompat, firebase, admob, google_maps, material");
            }

            boolean material = MATERIAL.equals(library);
            if (material) {
                if (bean.configurations == null) {
                    bean.configurations = new HashMap<>();
                }
                bean.configurations.put("material3", enabled);
            } else {
                bean.useYn = enabled ? ProjectLibraryBean.LIB_USE_Y : ProjectLibraryBean.LIB_USE_N;
            }

            if (appId != null) {
                bean.appId = appId;
            }
            if (data != null) {
                bean.data = data;
            }
            if (fields != null) {
                for (Map.Entry<String, JsonElement> entry : fields.entrySet()) {
                    JsonElement value = entry.getValue();
                    if (value == null || value.isJsonNull() || !value.isJsonPrimitive()) {
                        throw new IllegalArgumentException("Field '" + entry.getKey() + "' must be a string");
                    }
                    setBeanField(bean, entry.getKey(), value.getAsString());
                }
            }

            saveBean(libraries, library, bean);
            libraries.k();

            Material3LibraryManager material3 = new Material3LibraryManager(context.requireContext(), scId);
            JsonObject result = libraryJson(material ? APPCOMPAT : library, bean, material3);
            result.addProperty("saved", true);
            result.addProperty("library", library);
            result.addProperty("requested_enabled", enabled);
            if (material) {
                result.addProperty("effective_material3_enabled", material3.isMaterial3Enabled());
            }
            return McpToolResult.ok(result);
        }
    }

    private static final class Material3GetTool extends BaseTool {
        Material3GetTool() {
            super(new Builder("material3_get",
                    "Read the project's Material3 configuration: enabled state, dynamic colors and theme.")
                    .arg("sc_id", JsonSchema.string("Project ID"), null, true));
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = requireString(args, "sc_id");
            context.requireProject(scId);

            Material3LibraryManager material3 = new Material3LibraryManager(context.requireContext(), scId);
            JsonObject result = new JsonObject();
            result.addProperty("sc_id", scId);
            result.addProperty("appcompat_enabled", material3.isAppCompatEnabled());
            result.addProperty("material3_enabled", material3.isMaterial3Enabled());
            result.addProperty("dynamic_colors_enabled", material3.isDynamicColorsEnabled());
            result.addProperty("theme", material3.getTheme());
            result.addProperty("version_supported", false);
            result.addProperty("version_note", "Material3LibraryManager does not expose a Material3 version.");
            return McpToolResult.ok(result);
        }
    }

    private static final class LibraryDependenciesTool extends BaseTool {
        LibraryDependenciesTool() {
            super(new Builder("library_dependencies",
                    "List the Gradle dependencies Sketchware injects from the project's library "
                            + "settings (plus locally imported libraries). Component-driven dependencies "
                            + "are resolved at build time and are only noted.")
                    .arg("sc_id", JsonSchema.string("Project ID"), null, true));
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = requireString(args, "sc_id");
            context.requireProject(scId);

            iC libraries = jC.c(scId);
            List<BuiltInLibraries.BuiltInLibrary> excluded =
                    ExcludeBuiltInLibrariesActivity.getExcludedLibraries(scId);

            JsonArray dependencies = new JsonArray();
            dependencies.add("implementation fileTree(dir: 'libs', include: ['*.jar'])");

            boolean appCompatEnabled = libraries.c().isEnabled();
            if (appCompatEnabled && !isExcluded(BuiltInLibraries.ANDROIDX_APPCOMPAT, excluded)) {
                dependencies.add("implementation 'androidx.appcompat:appcompat:1.7.1'");
                dependencies.add("implementation 'com.google.android.material:material:1.12.0'");
            }
            boolean firebaseEnabled = libraries.d().isEnabled();
            if (firebaseEnabled) {
                dependencies.add("implementation platform('com.google.firebase:firebase-bom:34.1.0')");
            }
            boolean adMobEnabled = libraries.b().isEnabled();
            if (adMobEnabled && !isExcluded(BuiltInLibraries.PLAY_SERVICES_ADS, excluded)) {
                dependencies.add("implementation 'com.google.android.gms:play-services-ads:23.4.0'");
            }
            boolean mapsEnabled = libraries.e().isEnabled();
            if (mapsEnabled && !isExcluded(BuiltInLibraries.PLAY_SERVICES_MAPS, excluded)) {
                dependencies.add("implementation 'com.google.android.gms:play-services-maps:17.0.1'");
            }

            JsonArray localLibraries = localLibraryDependencies(scId);
            for (JsonElement dependency : localLibraries) {
                dependencies.add(dependency);
            }

            JsonObject result = new JsonObject();
            result.addProperty("sc_id", scId);
            result.add("dependencies", dependencies);

            JsonArray enabledLibraries = new JsonArray();
            enabledLibraries.add(libraryState(APPCOMPAT, libraries.c()));
            enabledLibraries.add(libraryState(FIREBASE, libraries.d()));
            enabledLibraries.add(libraryState(ADMOB, libraries.b()));
            enabledLibraries.add(libraryState(GOOGLE_MAPS, libraries.e()));
            result.add("libraries", enabledLibraries);

            Material3LibraryManager material3 = new Material3LibraryManager(context.requireContext(), scId);
            JsonObject material3State = new JsonObject();
            material3State.addProperty("enabled", material3.isMaterial3Enabled());
            material3State.addProperty("dynamic_colors", material3.isDynamicColorsEnabled());
            material3State.addProperty("theme", material3.getTheme());
            result.add("material3", material3State);

            JsonArray excludedNames = new JsonArray();
            for (BuiltInLibraries.BuiltInLibrary library : excluded) {
                excludedNames.add(library.getName());
            }
            result.add("excluded_builtin_libraries", excludedNames);
            result.addProperty("exclude_builtin_libraries_enabled",
                    ExcludeBuiltInLibrariesActivity.isExcludingEnabled(scId));
            result.add("local_library_dependencies", localLibraries);

            JsonArray notes = new JsonArray();
            notes.add("Component-driven dependencies (Firebase Auth/Database/Storage/Messaging, "
                    + "Glide, Gson, OkHttp, Lottie, ...) are resolved at build time from the project's contents.");
            notes.add("Material3 adds no Gradle line of its own; it uses the material library pulled in by AppCompat.");
            if (appCompatEnabled && !isExcluded(BuiltInLibraries.ANDROIDX_APPCOMPAT, excluded)) {
                notes.add("AppCompat also injects androidx.appcompat and material only when the project metadata "
                        + "requests them (metadata flag set by AppCompat or camera components).");
            }
            result.add("notes", notes);

            return McpToolResult.ok(result);
        }
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private static JsonObject libraryJson(String typeName, ProjectLibraryBean bean,
                                          Material3LibraryManager material3) {
        JsonObject json = new JsonObject();
        json.addProperty("type", bean.libType);
        json.addProperty("type_name", typeName);
        json.addProperty("enabled", bean.isEnabled());
        json.addProperty("use_yn", bean.useYn);
        json.addProperty("app_id", bean.appId);
        json.addProperty("data", bean.data);
        json.addProperty("reserved1", bean.reserved1);
        json.addProperty("reserved2", bean.reserved2);
        json.addProperty("reserved3", bean.reserved3);

        JsonArray adUnits = new JsonArray();
        if (bean.adUnits != null) {
            for (AdUnitBean adUnit : bean.adUnits) {
                JsonObject entry = new JsonObject();
                entry.addProperty("id", adUnit.id);
                entry.addProperty("name", adUnit.name);
                adUnits.add(entry);
            }
        }
        json.add("ad_units", adUnits);

        JsonArray testDevices = new JsonArray();
        if (bean.testDevices != null) {
            for (AdTestDeviceBean device : bean.testDevices) {
                testDevices.add(device.deviceId);
            }
        }
        json.add("test_devices", testDevices);

        JsonObject configurations = new JsonObject();
        if (bean.configurations != null) {
            for (Map.Entry<String, Object> entry : bean.configurations.entrySet()) {
                Object value = entry.getValue();
                if (value instanceof Boolean) {
                    configurations.addProperty(entry.getKey(), (Boolean) value);
                } else if (value instanceof Number) {
                    configurations.addProperty(entry.getKey(), (Number) value);
                } else if (value instanceof String) {
                    configurations.addProperty(entry.getKey(), (String) value);
                } else {
                    configurations.add(entry.getKey(), ToolSupport.gson().toJsonTree(value));
                }
            }
        }
        json.add("configurations", configurations);

        if (APPCOMPAT.equals(typeName) && material3 != null) {
            json.addProperty("material3", material3.isMaterial3Enabled());
            json.addProperty("dynamic_colors", material3.isDynamicColorsEnabled());
            json.addProperty("theme", material3.getTheme());
        }
        return json;
    }

    private static JsonObject libraryState(String typeName, ProjectLibraryBean bean) {
        JsonObject json = new JsonObject();
        json.addProperty("type_name", typeName);
        json.addProperty("enabled", bean.isEnabled());
        json.addProperty("use_yn", bean.useYn);
        return json;
    }

    /**
     * Verified getter mapping: AppCompat {@code c()}, Firebase {@code d()},
     * AdMob {@code b()}, Google Maps {@code e()}. Material3 lives in the
     * AppCompat bean's {@code configurations} map.
     */
    private static ProjectLibraryBean beanFor(iC libraries, String library) {
        return switch (library) {
            case APPCOMPAT, MATERIAL -> libraries.c();
            case FIREBASE -> libraries.d();
            case ADMOB -> libraries.b();
            case GOOGLE_MAPS -> libraries.e();
            default -> null;
        };
    }

    /**
     * Verified setter mapping: AppCompat {@code b(bean)}, Firebase
     * {@code c(bean)}, AdMob {@code a(bean)}, Google Maps {@code d(bean)}.
     */
    private static void saveBean(iC libraries, String library, ProjectLibraryBean bean) {
        switch (library) {
            case APPCOMPAT, MATERIAL -> libraries.b(bean);
            case FIREBASE -> libraries.c(bean);
            case ADMOB -> libraries.a(bean);
            case GOOGLE_MAPS -> libraries.d(bean);
            default -> throw new IllegalArgumentException("Unknown library '" + library + "'");
        }
    }

    private static void setBeanField(ProjectLibraryBean bean, String key, String value) {
        switch (key) {
            case "app_id" -> bean.appId = value;
            case "data" -> bean.data = value;
            case "reserved1" -> bean.reserved1 = value;
            case "reserved2" -> bean.reserved2 = value;
            case "reserved3" -> bean.reserved3 = value;
            default -> throw new IllegalArgumentException("Unsupported library field '" + key
                    + "'. Supported: app_id, data, reserved1, reserved2, reserved3");
        }
    }

    private static boolean isExcluded(String libraryName,
                                      List<BuiltInLibraries.BuiltInLibrary> excluded) {
        for (BuiltInLibraries.BuiltInLibrary library : excluded) {
            if (library.getName().equals(libraryName)) {
                return true;
            }
        }
        return false;
    }

    private static JsonArray localLibraryDependencies(String scId) {
        JsonArray result = new JsonArray();
        String path = FileUtil.getExternalStorageDir() + "/.sketchware/data/" + scId + "/local_library";
        if (!FileUtil.isExistFile(path)) {
            return result;
        }
        try {
            JsonElement parsed = JsonParser.parseString(FileUtil.readFile(path));
            if (!parsed.isJsonArray()) {
                return result;
            }
            for (JsonElement element : parsed.getAsJsonArray()) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonElement dependency = element.getAsJsonObject().get("dependency");
                if (dependency != null && !dependency.isJsonNull()) {
                    String value = dependency.getAsString();
                    if (!value.isEmpty()) {
                        result.add("implementation '" + value + "'");
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // A malformed local_library file contributes no dependencies, same as an unreadable one.
        }
        return result;
    }

    private static boolean requireBoolean(JsonObject args, String key) {
        JsonElement element = args.get(key);
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException("Missing required boolean argument '" + key + "'");
        }
        return element.getAsBoolean();
    }

    private LibraryTools() {
    }
}
