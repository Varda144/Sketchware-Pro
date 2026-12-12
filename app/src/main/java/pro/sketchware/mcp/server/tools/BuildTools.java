package pro.sketchware.mcp.server.tools;

import android.content.Context;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import a.a.a.ProjectBuilder;
import a.a.a.eC;
import a.a.a.hC;
import a.a.a.iC;
import a.a.a.jC;
import a.a.a.kC;
import a.a.a.wq;
import a.a.a.yq;
import mod.hey.studios.compiler.kotlin.KotlinCompilerBridge;
import mod.hey.studios.project.proguard.ProguardHandler;
import mod.hey.studios.project.stringfog.StringfogHandler;
import mod.jbk.build.BuildProgressReceiver;
import mod.jbk.build.BuiltInLibraries;
import mod.jbk.diagnostic.MissingFileException;
import pro.sketchware.mcp.server.BaseTool;
import pro.sketchware.mcp.server.JsonSchema;
import pro.sketchware.mcp.server.McpLog;
import pro.sketchware.mcp.server.McpServerContext;
import pro.sketchware.mcp.server.McpTool;
import pro.sketchware.mcp.server.McpToolResult;
import pro.sketchware.utility.FileUtil;

/**
 * Tools that compile and sign a project APK in the background.
 *
 * <p>The build pipeline mirrors {@code DesignActivity.BuildTask.doInBackground}
 * step by step. Builds run on a static single-thread executor so they outlive
 * the tool call that started them, and their state is kept in a static map keyed
 * by build ID.</p>
 */
public final class BuildTools {

    public static List<McpTool> tools() {
        List<McpTool> tools = new ArrayList<>();
        tools.add(new BuildStartTool());
        tools.add(new BuildStatusTool());
        tools.add(new BuildCancelTool());
        tools.add(new BuildListTool());
        tools.add(new BuildApkPathTool());
        return tools;
    }

    private static final class BuildStartTool extends BaseTool {
        BuildStartTool() {
            super(new Builder("build_start",
                    "Start compiling and signing the project APK in the background. Returns a build "
                            + "ID that can be polled with build_status.")
                    .arg("sc_id", JsonSchema.string("Project ID"), null, true)
                    .mutating());
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = requireString(args, "sc_id");
            context.requireProject(scId);
            if (!context.allowBuild()) {
                throw new SecurityException("build permission is disabled in MCP settings");
            }

            BuildState running = Builds.findRunning(scId);
            if (running != null) {
                return alreadyRunning(scId, running);
            }

            BuildState state = start(context, scId);
            if (state == null) {
                return alreadyRunning(scId, Builds.findRunning(scId));
            }
            JsonObject result = new JsonObject();
            result.addProperty("build_id", state.id);
            result.addProperty("sc_id", scId);
            result.addProperty("state", state.state);
            result.addProperty("step", state.step);
            return McpToolResult.ok(result);
        }

        private static McpToolResult alreadyRunning(String scId, BuildState running) {
            String buildId = running == null ? "unknown" : running.id;
            return McpToolResult.error("already_running",
                    "A build is already running for project '" + scId + "' (build_id=" + buildId + ")");
        }
    }

    private static final class BuildStatusTool extends BaseTool {
        BuildStatusTool() {
            super(new Builder("build_status",
                    "Return a build's full state, including the latest progress lines and the APK path "
                            + "once it succeeded.")
                    .arg("build_id", JsonSchema.string("Build ID returned by build_start"), null, true));
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String buildId = requireString(args, "build_id");
            BuildState state = Builds.STATES.get(buildId);
            if (state == null) {
                return McpToolResult.error("not_found", "Unknown build_id '" + buildId + "'");
            }
            return McpToolResult.ok(state.toJson(true));
        }
    }

    private static final class BuildCancelTool extends BaseTool {
        BuildCancelTool() {
            super(new Builder("build_cancel",
                    "Request cancellation of a running build. The pipeline stops between steps.")
                    .arg("build_id", JsonSchema.string("Build ID returned by build_start"), null, true)
                    .mutating());
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String buildId = requireString(args, "build_id");
            BuildState state = Builds.STATES.get(buildId);
            if (state == null) {
                return McpToolResult.error("not_found", "Unknown build_id '" + buildId + "'");
            }
            state.cancelled = true;
            state.onProgress("Canceling build...", -1);
            JsonObject result = new JsonObject();
            result.addProperty("build_id", state.id);
            result.addProperty("cancel_requested", true);
            result.addProperty("state", state.state);
            return McpToolResult.ok(result);
        }
    }

    private static final class BuildListTool extends BaseTool {
        BuildListTool() {
            super(new Builder("build_list",
                    "List every known build, newest first, optionally filtered by project.")
                    .arg("sc_id", JsonSchema.string("Optional project ID filter"), null, false));
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String scId = optString(args, "sc_id", null);
            if (scId != null) {
                context.requireProject(scId);
            }
            JsonArray builds = new JsonArray();
            for (BuildState state : Builds.all(scId)) {
                builds.add(state.toJson(false));
            }
            JsonObject result = new JsonObject();
            result.add("builds", builds);
            result.addProperty("count", builds.size());
            return McpToolResult.ok(result);
        }
    }

    private static final class BuildApkPathTool extends BaseTool {
        BuildApkPathTool() {
            super(new Builder("build_apk_path",
                    "Return the signed APK path and size for a successful build.")
                    .arg("build_id", JsonSchema.string("Build ID returned by build_start"), null, true));
        }

        @Override
        public McpToolResult call(McpServerContext context, JsonObject args) {
            String buildId = requireString(args, "build_id");
            BuildState state = Builds.STATES.get(buildId);
            if (state == null) {
                return McpToolResult.error("not_found", "Unknown build_id '" + buildId + "'");
            }
            if (!BuildState.SUCCEEDED.equals(state.state)) {
                return McpToolResult.error("not_succeeded",
                        "Build '" + buildId + "' is " + state.state + ", not " + BuildState.SUCCEEDED);
            }
            if (state.apkPath == null) {
                return McpToolResult.error("apk_missing", "Build succeeded but no APK path was recorded");
            }
            File apk = new File(state.apkPath);
            if (!apk.isFile()) {
                return McpToolResult.error("apk_missing", "APK no longer exists at " + state.apkPath);
            }
            JsonObject result = new JsonObject();
            result.addProperty("build_id", state.id);
            result.addProperty("apk_path", state.apkPath);
            result.addProperty("size", apk.length());
            return McpToolResult.ok(result);
        }
    }

    // ---------------------------------------------------------------------
    // Background build
    // ---------------------------------------------------------------------

    /**
     * The pipeline, copied from DesignActivity.BuildTask.doInBackground. The
     * custom icon block is intentionally skipped because it depends on extra
     * project metadata state.
     */
    private static void execute(McpServerContext context, BuildState state) {
        McpLog.add("info", "Build " + state.id + " started for project " + state.scId);
        try {
            if (stopped(state)) {
                return;
            }
            Context appContext = context.requireContext().getApplicationContext();
            yq q = new yq(appContext, state.scId);

            state.onProgress("Deleting temporary files...", 1);
            FileUtil.deleteFile(q.projectMyscPath);
            q.c(appContext);
            q.a();
            q.a(appContext, wq.e("600"));

            state.onProgress("Generating source code...", 2);
            kC resourceManager = jC.d(state.scId);
            resourceManager.b(q.resDirectoryPath + File.separator + "drawable-xhdpi");
            resourceManager = jC.d(state.scId);
            resourceManager.c(q.resDirectoryPath + File.separator + "raw");
            resourceManager = jC.d(state.scId);
            resourceManager.a(q.assetsPath + File.separator + "fonts");

            ProjectBuilder builder = new ProjectBuilder(state, appContext, q);
            hC fileManager = jC.b(state.scId);
            eC dataManager = jC.a(state.scId);
            iC libraryManager = jC.c(state.scId);
            q.a(libraryManager, fileManager, dataManager);
            builder.buildBuiltInLibraryInformation();
            q.b(fileManager, dataManager, libraryManager, builder.getBuiltInLibraryManager());
            q.f();
            q.e();

            builder.maybeExtractAapt2();
            if (stopped(state)) {
                return;
            }

            state.onProgress("Extracting built-in libraries...", 3);
            BuiltInLibraries.extractCompileAssets(state);
            if (stopped(state)) {
                return;
            }

            state.onProgress("AAPT2 is running...", 8);
            builder.compileResources();
            if (stopped(state)) {
                return;
            }

            state.onProgress("Generating view binding...", 11);
            builder.generateViewBinding();
            if (stopped(state)) {
                return;
            }

            KotlinCompilerBridge.compileKotlinCodeIfPossible(state, builder);
            if (stopped(state)) {
                return;
            }

            state.onProgress("Java is compiling...", 13);
            builder.compileJavaCode();
            if (stopped(state)) {
                return;
            }

            new StringfogHandler(state.scId).start(state, builder);
            if (stopped(state)) {
                return;
            }

            new ProguardHandler(state.scId).start(state, builder);
            if (stopped(state)) {
                return;
            }

            state.onProgress(builder.getDxRunningText(), 17);
            builder.createDexFilesFromClasses();
            if (stopped(state)) {
                return;
            }

            state.onProgress("Merging DEX files...", 18);
            builder.getDexFilesReady();
            if (stopped(state)) {
                return;
            }

            state.onProgress("Building APK...", 19);
            builder.buildApk();
            if (stopped(state)) {
                return;
            }

            state.onProgress("Signing APK...", 20);
            builder.signDebugApk();
            if (stopped(state)) {
                return;
            }

            state.succeed(q.finalToInstallApkPath);
        } catch (MissingFileException e) {
            File missing = e.getMissingFile();
            String path = missing == null ? "(unknown)" : missing.getAbsolutePath();
            state.fail("Missing " + (e.isMissingDirectory() ? "directory" : "file") + ": " + path,
                    stackTrace(e));
        } catch (Throwable throwable) {
            state.fail(describe(throwable), stackTrace(throwable));
        }
    }

    private static synchronized BuildState start(McpServerContext context, String scId) {
        if (Builds.findRunning(scId) != null) {
            return null;
        }
        BuildState state = new BuildState(UUID.randomUUID().toString(), scId,
                Builds.COUNTER.incrementAndGet());
        Builds.STATES.put(state.id, state);
        Builds.EXECUTOR.execute(() -> execute(context, state));
        return state;
    }

    private static boolean stopped(BuildState state) {
        if (!state.cancelled) {
            return false;
        }
        state.markCancelled();
        return true;
    }

    private static String describe(Throwable throwable) {
        String message = throwable.getMessage();
        return throwable.getClass().getSimpleName()
                + (message == null || message.isEmpty() ? "" : ": " + message);
    }

    /** First 20 lines of a stack trace, as required by the tool result format. */
    private static String stackTrace(Throwable throwable) {
        StringWriter writer = new StringWriter();
        throwable.printStackTrace(new PrintWriter(writer));
        String[] lines = writer.toString().split("\n");
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < Math.min(20, lines.length); i++) {
            if (i > 0) {
                builder.append('\n');
            }
            builder.append(lines[i].trim());
        }
        return builder.toString();
    }

    private static final class BuildState implements BuildProgressReceiver {
        static final String RUNNING = "RUNNING";
        static final String SUCCEEDED = "SUCCEEDED";
        static final String FAILED = "FAILED";
        static final String CANCELLED = "CANCELLED";
        private static final int MAX_PROGRESS_LINES = 200;

        final String id;
        final String scId;
        final int sequence;
        final long startedAt;
        volatile String state = RUNNING;
        volatile int step;
        volatile String message = "Queued";
        volatile long finishedAt;
        volatile String apkPath;
        volatile String error;
        volatile boolean cancelled;
        private final Deque<String> progressLines = new ArrayDeque<>();

        BuildState(String id, String scId, int sequence) {
            this.id = id;
            this.scId = scId;
            this.sequence = sequence;
            this.startedAt = System.currentTimeMillis();
        }

        @Override
        public void onProgress(String progress, int step) {
            this.step = step;
            this.message = progress;
            synchronized (progressLines) {
                progressLines.addLast((step >= 0 ? "[" + step + "] " : "") + progress);
                while (progressLines.size() > MAX_PROGRESS_LINES) {
                    progressLines.removeFirst();
                }
            }
        }

        List<String> progressTail(int maxLines) {
            synchronized (progressLines) {
                List<String> all = new ArrayList<>(progressLines);
                int from = Math.max(0, all.size() - Math.max(1, maxLines));
                return all.subList(from, all.size());
            }
        }

        int progressLineCount() {
            synchronized (progressLines) {
                return progressLines.size();
            }
        }

        void succeed(String apkPath) {
            this.apkPath = apkPath;
            this.message = "Build finished";
            this.state = SUCCEEDED;
            this.finishedAt = System.currentTimeMillis();
            McpLog.add("info", "Build " + id + " succeeded: " + apkPath);
        }

        void fail(String message, String error) {
            this.message = message == null ? "Build failed" : message;
            this.error = error;
            this.state = FAILED;
            this.finishedAt = System.currentTimeMillis();
            McpLog.add("error", "Build " + id + " failed: " + this.message);
        }

        void markCancelled() {
            this.message = "Build cancelled";
            this.state = CANCELLED;
            this.finishedAt = System.currentTimeMillis();
            McpLog.add("info", "Build " + id + " cancelled");
        }

        JsonObject toJson(boolean includeProgress) {
            JsonObject json = new JsonObject();
            json.addProperty("build_id", id);
            json.addProperty("sc_id", scId);
            json.addProperty("sequence", sequence);
            json.addProperty("state", state);
            json.addProperty("step", step);
            json.addProperty("message", message);
            json.addProperty("started_at", startedAt);
            json.addProperty("finished_at", finishedAt);
            json.addProperty("elapsed_ms",
                    (finishedAt > 0 ? finishedAt : System.currentTimeMillis()) - startedAt);
            json.addProperty("cancel_requested", cancelled);
            if (apkPath != null) {
                json.addProperty("apk_path", apkPath);
            }
            if (error != null) {
                json.addProperty("error", error);
            }
            if (includeProgress) {
                JsonArray lines = new JsonArray();
                for (String line : progressTail(50)) {
                    lines.add(line);
                }
                json.add("progress", lines);
                json.addProperty("progress_line_count", progressLineCount());
            }
            return json;
        }
    }

    private static final class Builds {
        static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "mcp-build-worker");
            thread.setDaemon(true);
            return thread;
        });
        static final ConcurrentHashMap<String, BuildState> STATES = new ConcurrentHashMap<>();
        static final AtomicInteger COUNTER = new AtomicInteger();

        static BuildState findRunning(String scId) {
            for (BuildState state : STATES.values()) {
                if (state.scId.equals(scId) && BuildState.RUNNING.equals(state.state)) {
                    return state;
                }
            }
            return null;
        }

        static List<BuildState> all(String scId) {
            List<BuildState> states = new ArrayList<>(STATES.values());
            if (scId != null) {
                states.removeIf(state -> !state.scId.equals(scId));
            }
            states.sort((a, b) -> Long.compare(b.startedAt, a.startedAt));
            return states;
        }
    }

    private BuildTools() {
    }
}
