package pro.sketchware.mcp.server;

import android.content.Context;

import java.io.File;

import a.a.a.wq;

/**
 * Per-call environment handed to tools. Wraps the application context and the
 * current settings snapshot so a tool can never use a stale permission flag.
 */
public final class McpServerContext {

    private final Context appContext;
    private final McpConfig config;

    public McpServerContext(Context appContext, McpConfig config) {
        this.appContext = appContext;
        this.config = config;
    }

    public Context context() {
        return appContext;
    }

    public McpConfig config() {
        return config;
    }

    public Context requireContext() {
        if (appContext == null) {
            throw new IllegalStateException("Android context is unavailable in this environment");
        }
        return appContext;
    }

    /**
     * Directory that stores a project's metadata
     * ({@code .sketchware/mysc/list/<id>}), including the {@code project} file.
     *
     * <p>Note the three distinct roots Sketchware uses:
     * {@code wq.c()} = {@code .sketchware/mysc/list/<id>} (metadata),
     * {@code wq.d()} = {@code .sketchware/mysc/<id>} (generated sources) and
     * {@code wq.b()} = {@code .sketchware/data/<id>} (serialized views/logic).</p>
     */
    public File projectDirectory(String scId) {
        return new File(wq.c(scId));
    }

    /** Directory that stores a project's generated workspace ({@code .sketchware/data/<id>}). */
    public File workspaceDirectory(String scId) {
        return new File(wq.b(scId));
    }

    public void requireProject(String scId) {
        if (scId == null || scId.trim().isEmpty()) {
            throw new IllegalArgumentException("Missing required argument 'sc_id'");
        }
        File project = new File(wq.c(scId.trim()), "project");
        if (!project.isFile()) {
            throw new IllegalArgumentException("Unknown project '" + scId.trim() + "'");
        }
    }

    /** True when mutating tools are permitted for this call. */
    public boolean allowWrite() {
        return config == null || config.isAllowWrite();
    }

    /** True when code generation / build tools are permitted for this call. */
    public boolean allowBuild() {
        return config == null || config.isAllowBuild();
    }

    /** True when a bearer token is required for network clients. */
    public boolean requireToken() {
        return config != null && (!config.getToken().isEmpty() || config.isBindLan());
    }

    /**
     * Persists every manager of a project exactly like the design editor's
     * "save all" routine in {@code DesignActivity.ProjectSaver}.
     *
     * <p>Sketchware keeps two copies: {@code .sketchware/data/<id>} is the
     * canonical copy and {@code .sketchware/bak/<id>} is the working copy that
     * {@code jC.*(scId)} prefers on a cold load. {@code eC.j()}, {@code hC.m()}
     * and friends write the canonical copy and delete the stale working copy,
     * so a fresh process reads the saved data. Calling only the {@code k()}
     * variants would write the working copy and leave the canonical one stale,
     * which is why this helper mirrors the editor sequence below.</p>
     */
    public void saveProject(String scId) {
        String id = scId.trim();
        // Resources, file list, views/logic, then libraries: same order as
        // DesignActivity.ProjectSaver.doInBackground().
        a.a.a.jC.d(id).a();
        a.a.a.jC.b(id).m();
        a.a.a.jC.a(id).j();
        a.a.a.jC.d(id).x();
        a.a.a.jC.c(id).l();
    }
}
