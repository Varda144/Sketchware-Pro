package pro.sketchware.mcp.server.tools;

import android.content.Context;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import a.a.a.ProjectBuilder;
import a.a.a.eC;
import a.a.a.hC;
import a.a.a.iC;
import a.a.a.jC;
import a.a.a.yq;
import pro.sketchware.mcp.server.BaseTool;
import pro.sketchware.mcp.server.JsonSchema;
import pro.sketchware.mcp.server.McpLog;
import pro.sketchware.mcp.server.McpServerContext;
import pro.sketchware.mcp.server.McpTool;
import pro.sketchware.mcp.server.McpToolResult;
import pro.sketchware.mcp.server.ToolSupport;

/**
 * Tools that generate and inspect the source tree Sketchware produces for a
 * project ({@code .sketchware/mysc/<sc_id>}).
 *
 * <p>The generator is {@link yq}: metadata is initialised with
 * {@code yq.a(libraryManager, fileManager, dataManager)}, files are written by
 * {@code yq.b(fileManager, dataManager, libraryManager, builtInLibraryManager)}
 * and {@code yq.f()}/{@code yq.e()} reset and recreate the build directories,
 * exactly like {@code DesignActivity.BuildTask} does before compiling.</p>
 */
public final class CodeTools {

    /** Maximum number of bytes returned by {@code code_read_file}. */
    private static final int MAX_READ_BYTES = 1024 * 1024;

    public static List<McpTool> tools() {
        List<McpTool> tools = new ArrayList<>();
        tools.add(new CodeGenerateTool());
        tools.add(new CodeReadFileTool());
        tools.add(new CodeWriteFileTool());
        tools.add(new CodeListFilesTool());
        return tools;
    }

    private static final class CodeGenerateTool extends BaseTool {
        CodeGenerateTool() {
            super(new Builder("code_generate",
                    "Generate the project's Java, XML and Gradle source tree. This writes files into "
                            + "the project directory and returns a small summary, not the contents.")
                    .arg("sc_id", JsonSchema.string("Project ID"), null, true)
                    .arg("kind", JsonSchema.stringEnum(
                            "What the summary reports on (default all). The Sketchware generator emits "
                                    + "Java and XML in one pass; kind only filters the summary.",
                            "all", "java", "xml"), null, false)
                    .mutating());
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = requireString(args, "sc_id");
            context.requireProject(scId);
            String kind = optString(args, "kind", "all").trim().toLowerCase(Locale.ROOT);
            if (!kind.equals("all") && !kind.equals("java") && !kind.equals("xml")) {
                throw new IllegalArgumentException(
                        "Unknown kind '" + kind + "'. Expected one of: all, java, xml");
            }

            Context appContext = context.requireContext().getApplicationContext();
            yq workspace = new yq(appContext, scId);
            ProjectBuilder builder = new ProjectBuilder(
                    (progress, step) -> McpLog.add("debug", "code_generate [" + step + "] " + progress),
                    appContext, workspace);

            iC libraries = jC.c(scId);
            hC files = jC.b(scId);
            eC data = jC.a(scId);

            workspace.a(libraries, files, data);
            builder.buildBuiltInLibraryInformation();
            workspace.b(files, data, libraries, builder.getBuiltInLibraryManager());
            workspace.f();
            workspace.e();

            JsonObject result = new JsonObject();
            result.addProperty("sc_id", scId);
            result.addProperty("kind", kind);
            result.addProperty("generated", true);
            result.addProperty("project_root", workspace.projectMyscPath);
            result.addProperty("java_root", workspace.javaFilesPath);
            result.addProperty("res_root", workspace.resDirectoryPath);
            result.addProperty("android_manifest", workspace.androidManifestPath);
            result.add("summary", summarize(workspace, kind));
            if (!kind.equals("all")) {
                result.addProperty("note",
                        "The Sketchware generator emits Java and XML in one pass; kind only filters the summary.");
            }
            McpLog.add("info", "code_generate finished for project " + scId);
            return McpToolResult.ok(result);
        }
    }

    private static final class CodeReadFileTool extends BaseTool {
        CodeReadFileTool() {
            super(new Builder("code_read_file",
                    "Read one generated project file (Java, XML, Gradle, ...) by its path relative to "
                            + "the generated project directory. Content is capped at 1 MB.")
                    .arg("sc_id", JsonSchema.string("Project ID"), null, true)
                    .arg("generated_path", JsonSchema.string(
                            "Path relative to the generated project directory, e.g. "
                                    + "app/src/main/java/com/example/MainActivity.java"), null, true));
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) throws Exception {
            String scId = requireString(args, "sc_id");
            context.requireProject(scId);
            String generatedPath = requireString(args, "generated_path");

            yq workspace = new yq(context.requireContext().getApplicationContext(), scId);
            File root = new File(workspace.projectMyscPath);
            File file = ToolSupport.resolveInside(root, generatedPath);
            if (!file.isFile()) {
                return McpToolResult.error("not_found",
                        "No generated file at '" + generatedPath + "' in " + root.getAbsolutePath());
            }

            boolean[] truncated = new boolean[1];
            String content = readCapped(file, MAX_READ_BYTES, truncated);

            JsonObject result = new JsonObject();
            result.addProperty("sc_id", scId);
            result.addProperty("path", relativePath(root, file));
            result.addProperty("size", file.length());
            result.addProperty("truncated", truncated[0]);
            result.addProperty("content", content);
            return McpToolResult.ok(result);
        }
    }

    private static final class CodeWriteFileTool extends BaseTool {
        CodeWriteFileTool() {
            super(new Builder("code_write_file",
                    "Write a generated project file. A bare file name is routed through the "
                            + "Sketchware generator (Java files, AndroidManifest.xml, values XML, layouts); "
                            + "a relative path is written below the generated project directory.")
                    .arg("sc_id", JsonSchema.string("Project ID"), null, true)
                    .arg("generated_path", JsonSchema.string(
                            "Bare file name or path relative to the generated project directory"), null, true)
                    .arg("content", JsonSchema.string("New file content"), null, true)
                    .mutating());
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) throws Exception {
            String scId = requireString(args, "sc_id");
            context.requireProject(scId);
            String generatedPath = requireString(args, "generated_path");
            if (!args.has("content") || args.get("content").isJsonNull()) {
                throw new IllegalArgumentException("Missing required argument 'content'");
            }
            String content = args.get("content").getAsString();

            yq workspace = new yq(context.requireContext().getApplicationContext(), scId);
            File root = new File(workspace.projectMyscPath);

            JsonObject result = new JsonObject();
            result.addProperty("sc_id", scId);
            result.addProperty("path", generatedPath);
            result.addProperty("size", content.getBytes(StandardCharsets.UTF_8).length);

            if (isBareFileName(generatedPath)) {
                workspace.a(generatedPath, content);
                result.addProperty("written", true);
                result.addProperty("routed_by_generator", true);
            } else {
                File file = ToolSupport.resolveInside(root, generatedPath);
                ToolSupport.writeText(file, content);
                result.addProperty("written", true);
                result.addProperty("routed_by_generator", false);
                result.addProperty("absolute_path", file.getAbsolutePath());
            }
            McpLog.add("info", "code_write_file wrote " + generatedPath + " for project " + scId);
            return McpToolResult.ok(result);
        }
    }

    private static final class CodeListFilesTool extends BaseTool {
        CodeListFilesTool() {
            super(new Builder("code_list_files",
                    "List the generated source tree: Java files, layouts, values and whether "
                            + "AndroidManifest.xml exists. Returns generated=false for a project that has "
                            + "not been generated yet.")
                    .arg("sc_id", JsonSchema.string("Project ID"), null, true));
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) throws Exception {
            String scId = requireString(args, "sc_id");
            context.requireProject(scId);

            yq workspace = new yq(context.requireContext().getApplicationContext(), scId);
            File root = new File(workspace.projectMyscPath);
            File javaRoot = new File(workspace.javaFilesPath);
            File layoutRoot = new File(workspace.layoutFilesPath);
            File valuesRoot = new File(workspace.resDirectoryPath, "values");
            File manifest = new File(workspace.androidManifestPath);

            boolean generated = javaRoot.isDirectory() || layoutRoot.isDirectory()
                    || valuesRoot.isDirectory() || manifest.isFile();

            JsonObject result = new JsonObject();
            result.addProperty("sc_id", scId);
            result.addProperty("generated", generated);
            result.addProperty("project_root", workspace.projectMyscPath);
            result.addProperty("java_root", workspace.javaFilesPath);
            result.addProperty("layout_root", workspace.layoutFilesPath);
            result.addProperty("android_manifest", manifest.isFile());

            result.add("java_files", generated && javaRoot.isDirectory()
                    ? ToolSupport.listFiles(javaRoot, 40) : new JsonArray());
            result.add("layout_files", generated && layoutRoot.isDirectory()
                    ? ToolSupport.listFiles(layoutRoot, 10) : new JsonArray());
            result.add("value_files", generated && valuesRoot.isDirectory()
                    ? ToolSupport.listFiles(valuesRoot, 5) : new JsonArray());

            if (generated) {
                result.add("android_manifest_entry",
                        manifest.isFile() ? ToolSupport.fileEntry(manifest, root) : new JsonObject());
            }
            return McpToolResult.ok(result);
        }
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private static JsonObject summarize(yq workspace, String kind) {
        Counters counters = new Counters();
        countFiles(new File(workspace.generatedFilesPath), counters, 0);

        JsonObject summary = new JsonObject();
        summary.addProperty("java_files", counters.javaFiles);
        summary.addProperty("xml_files", counters.xmlFiles);
        summary.addProperty("other_files", counters.otherFiles);
        summary.addProperty("total_bytes", counters.totalBytes);
        summary.addProperty("reported_files", switch (kind) {
            case "java" -> counters.javaFiles;
            case "xml" -> counters.xmlFiles;
            default -> counters.javaFiles + counters.xmlFiles + counters.otherFiles;
        });
        summary.addProperty("android_manifest", new File(workspace.androidManifestPath).isFile());
        return summary;
    }

    private static final class Counters {
        int javaFiles;
        int xmlFiles;
        int otherFiles;
        long totalBytes;
    }

    private static void countFiles(File directory, Counters counters, int depth) {
        if (directory == null || depth > 40) {
            return;
        }
        File[] children = directory.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (child.isDirectory()) {
                if (!child.getName().startsWith(".")) {
                    countFiles(child, counters, depth + 1);
                }
                continue;
            }
            String name = child.getName().toLowerCase(Locale.ROOT);
            if (name.endsWith(".java")) {
                counters.javaFiles++;
            } else if (name.endsWith(".xml")) {
                counters.xmlFiles++;
            } else {
                counters.otherFiles++;
            }
            counters.totalBytes += child.length();
        }
    }

    private static String readCapped(File file, int maxBytes, boolean[] truncated) throws IOException {
        int limit = (int) Math.min(maxBytes, file.length());
        byte[] buffer = new byte[Math.max(1, limit)];
        int read = 0;
        try (FileInputStream input = new FileInputStream(file)) {
            while (read < buffer.length) {
                int count = input.read(buffer, read, buffer.length - read);
                if (count < 0) {
                    break;
                }
                read += count;
            }
        }
        truncated[0] = file.length() > read;
        return new String(buffer, 0, read, StandardCharsets.UTF_8);
    }

    private static String relativePath(File root, File file) {
        String rootPath = root.getAbsolutePath();
        String filePath = file.getAbsolutePath();
        if (filePath.startsWith(rootPath + File.separator)) {
            return filePath.substring(rootPath.length() + 1);
        }
        return file.getPath();
    }

    private static boolean isBareFileName(String path) {
        return path.indexOf('/') < 0 && path.indexOf('\\') < 0;
    }

    private CodeTools() {
    }
}
