package pro.sketchware.mcp.server;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** File and JSON helpers shared by the MCP tool implementations. */
public final class ToolSupport {

    public static final long MAX_TEXT_FILE_BYTES = 4L * 1024L * 1024L;

    public static Gson gson() {
        return McpGson.plain();
    }

    public static Gson beansGson() {
        return McpGson.beans();
    }

    public static String readText(File file) throws IOException {
        if (!file.isFile()) {
            throw new IOException("File not found: " + file.getName());
        }
        if (file.length() > MAX_TEXT_FILE_BYTES) {
            throw new IOException("File too large to read (" + file.length() + " bytes)");
        }
        try (InputStream input = new FileInputStream(file)) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
            return output.toString(StandardCharsets.UTF_8.name());
        }
    }

    public static void writeText(File file, String content) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("Unable to create directory " + parent.getAbsolutePath());
        }
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write((content == null ? "" : content).getBytes(StandardCharsets.UTF_8));
        }
    }

    public static JsonObject fileEntry(File file, File root) {
        JsonObject entry = new JsonObject();
        String relative = root == null ? file.getName()
                : root.toURI().relativize(file.toURI()).getPath();
        entry.addProperty("path", relative);
        entry.addProperty("name", file.getName());
        entry.addProperty("directory", file.isDirectory());
        entry.addProperty("size", file.isFile() ? file.length() : 0);
        entry.addProperty("modified", file.lastModified());
        return entry;
    }

    public static JsonArray listFiles(File root, int maxDepth) throws IOException {
        List<File> files = new ArrayList<>();
        collect(root, root, files, 0, Math.max(1, maxDepth));
        JsonArray array = new JsonArray();
        for (File file : files) {
            array.add(fileEntry(file, root));
        }
        return array;
    }

    private static void collect(File root, File dir, List<File> out, int depth, int maxDepth)
            throws IOException {
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        List<File> sorted = new ArrayList<>();
        Collections.addAll(sorted, children);
        sorted.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File child : sorted) {
            if (child.isDirectory() && child.getName().startsWith(".")) {
                continue;
            }
            out.add(child);
            if (child.isDirectory() && depth + 1 < maxDepth) {
                collect(root, child, out, depth + 1, maxDepth);
            }
        }
    }

    /** Resolves a relative path and rejects escapes outside the root directory. */
    public static File resolveInside(File root, String relativePath) throws IOException {
        if (relativePath == null || relativePath.trim().isEmpty()) {
            throw new IOException("Empty path");
        }
        File resolved = new File(root, relativePath.trim());
        String rootPath = root.getCanonicalPath();
        String resolvedPath = resolved.getCanonicalPath();
        if (!resolvedPath.equals(rootPath) && !resolvedPath.startsWith(rootPath + File.separator)) {
            throw new IOException("Path escapes the project directory");
        }
        return resolved;
    }

    public static void deleteRecursively(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private ToolSupport() {
    }
}
