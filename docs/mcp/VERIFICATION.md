# MCP server — verification record

This file records **what was actually checked** for the native in-app MCP server, with
the evidence for each claim, and — just as important — what was **not** checked. Nothing
below is inferred from reading code alone unless it says so.

Branch: `native-mcp` · Verified commits: `92bff97` (first green build), `9658c45`
(head at the time of writing) · Date: 2026-12-12

## 1. Android CI build (executed)

Workflow `.github/workflows/build-sketchware.yml`, run
[48996891043](https://github.com/Varda144/Sketchware-Pro/actions/runs/48996891043)
on `92bff97`, conclusion **success**. The same workflow passed again on the later
documentation and CI commits: run
[48999463863](https://github.com/Varda144/Sketchware-Pro/actions/runs/48999463863)
(`74f80b9`) and run
[49002534071](https://github.com/Varda144/Sketchware-Pro/actions/runs/49002534071)
(`9658c45`).

| # | Step | Result |
||---|------|--------|
| 1–9 | checkout, JDK 17, Gradle, locate preinstalled SDK, ensure platform 36, `local.properties`, `google-services.json`, wrapper `chmod` | success |
| 10 | Validate Gradle configuration | success |
| 11 | Assemble debug APK | success |
| 12 | Assemble release APK | success |
| 13 | Run JVM unit tests | success (see §2) |
| 14 | Upload APK artifacts | success |
| 15 | Upload unit test report | success |
| 16 | Upload build diagnostics on failure | skipped (only runs on failure) |

The pre-existing `Android CI` (`android.yml`) had been red on this repo for unrelated
reasons. Two defects were fixed so it builds too: it invoked the runner's system
`gradle` instead of `./gradlew` (newer Gradle removed the internal APIs AGP 8.12
needs), and it never provided `google-services.json` when the
`GOOGLE_SERVICES_JSON` secret is absent. Its run
[49002534085](https://github.com/Varda144/Sketchware-Pro/actions/runs/49002534085)
is now **success** as well.

### Artifacts

| Artifact | Size | Contains |
|----------|------|----------|
| `sketchware-pro-apks` | 265,923,434 B | `app-debug.apk` 143,592,378 B, `app-release.apk` 129,271,941 B |
| `unit-test-report` | 16,639 B | JUnit HTML report |

The mirror repository `Varda144/Sketchware-Pro-MCP` builds the same tree on its own:
run [49002715001](https://github.com/Varda144/Sketchware-Pro-MCP/actions/runs/49002715001)
produced `sketchware-pro-apks` (265,923,991 B) and `unit-test-report` (16,587 B).

### APK content inspection (local, on the downloaded artifacts)

Checked by unzipping the release and debug APKs and scanning `classes*.dex` /
`AndroidManifest.xml`:

- All 19 core classes are present: `McpServer`, `McpHttpServer`, `McpService`,
  `McpRegistry`, `McpAuth`, `McpRateLimiter`, `McpLog`, `McpConfig`, `McpGson`,
  `McpServerContext`, `McpServerController`, `McpServerTools`, `McpResources`,
  `McpPrompts`, `McpTool`, `McpToolResult`, `BaseTool`, `JsonSchema`, `ToolSupport`.
- All 9 files of the `pro.sketchware.mcp.server.tools` package are present
  (`ProjectTools`, `ViewTools`, `LogicTools`, `ResourceTools`, `LibraryTools`,
  `CodeTools`, `BuildTools`, `ServerTools`, `ViewJson`).
- Tool name strings from every tool class are present, e.g. `project_list`,
  `view_add`, `block_set`, `build_start`, `server_status`, `code_generate`,
  `library_list`, `permission_list`, `resource_import`, `event_add`, `component_add`.
- `McpSettingsFragment` and the `fragment_settings_mcp` layout are present.
- The binary manifest string pool contains `pro.sketchware.mcp.server.McpService` and
  the `FOREGROUND_SERVICE` permission in **both** APKs.
- `app-release.apk` carries an APK Signing Block with a v2 signature block
  (`0x7109871a`); `minSdk = 26`, so v2-only signing is installable. The release build
  is signed with the repo's `testkey` debug signing config, as configured in
  `app/build.gradle`.

## 2. JVM unit tests (executed in CI and locally)

`pro.sketchware.mcp.server` — **37 tests, 0 failures**. Classes:
`JsonSchemaTest`, `McpAuthTest`, `McpRateLimiterTest`, `McpRegistryTest`.

What those tests prove:

- JSON-Schema generation emits the expected types/required lists for tool inputs.
- `McpAuth` accepts the configured token via `Authorization: Bearer` and
  `X-MCP-Token`, rejects wrong/absent tokens when a token is required, and does not
  treat the `?token=` fallback as overriding a wrong header.
- `McpRateLimiter` blocks past the configured budget inside the window and recovers
  after it.
- `McpRegistry` dispatches known tools, returns gating errors for mutating/build tools
  when write or build access is disabled, and returns a structured `unknown_tool`
  result (not a JSON-RPC error) for an unknown name.

### Pre-existing, unrelated failure

The same CI run reported one failure outside this feature:
`pro.sketchware.ai.NLPlanValidatorTest.fencedJsonExtracted` — `NLPlanValidator` does
not strip a Markdown code fence, so fenced JSON fails validation. That test and the
class under test both come from base commit `e648c56`; this branch does not touch
`pro/sketchware/ai/**`. It is reported here rather than silently fixed so the MCP
change stays scoped.

## 3. Local javac check (executed)

The protocol/server/tool layer is Android-light by design, so it was compiled against
the real app jars (`app/libs/a.a.a-important-classes.jar`,
`a.a.a-notimportant-classes.jar`, `base_libs.jar`), `android.jar` (API 36), Gson and
the AndroidX annotation jar:

```sh
javac -nowarn -proc:none -Xmaxerrs 100000 -encoding UTF-8 \
  -source 17 -target 17 \
  -cp "android.jar:gson.jar:annotation.jar:app/libs/*.jar" \
  -sourcepath app/src/main/java -d /tmp/mcpout @/tmp/mcpfiles.txt
```

Result: **27 files, 0 errors inside `pro/sketchware/mcp/**`** (the remaining errors are
transitive UI sources that need AndroidX/`R`, which are not on this classpath).

Not covered by this check (they need AndroidX, WebView or generated `R` and were only
compiled by CI): `McpService.java` and `McpSettingsFragment.java`. CI compiles both —
the APK inspection in §1 confirms they are in the shipped dex.

## 4. Not verified — on-device runtime

No Android device or emulator was available to this session, so the following are
**implemented and compile-verified, but not executed**:

- Starting and stopping the server from Settings → MCP Server, and the foreground
  service notification lifecycle (including stop-on-task-removal behaviour).
- A real HTTP handshake on the device (`POST /mcp` `initialize`, `tools/list`,
  `tools/call`, `GET /health`) and the token/LAN/rate-limit behaviour at runtime.
- Any authenticated tool call against a real Sketchware project, a real view/block
  edit, and a real `ProjectBuilder` APK build triggered through `build_start`.
- End-to-end registration of the device endpoint in OpenCode, Claude Code, Codex or
  Hermes. The config snippets in [CLIENTS.md](CLIENTS.md) are written against the
  protocol handlers in this codebase and the documented MCP transport, not against a
  captured live session.

To close this gap, on a device with one of the built APKs installed:

1. Settings → MCP Server → enable, keep the default loopback bind, press Start; the
   status row must read running and show `127.0.0.1:8765`.
2. `curl -s http://127.0.0.1:8765/health` (from Termux) must return healthy JSON
   without a token.
3. `POST /mcp` an `initialize` request, then `tools/list`; expect the 40 tools.
4. Call a read tool (`project_list`), then a mutating one (`project_update`) with
   writes disabled and confirm the `permission_denied` structured error, then enable
   writes and repeat.
5. Enable LAN access, set a token, and confirm a call without the token is rejected
   with 401 while the same call with `Authorization: Bearer <token>` succeeds.
