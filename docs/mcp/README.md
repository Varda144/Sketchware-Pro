# Sketchware Pro MCP Server

An **embedded** [Model Context Protocol](https://modelcontextprotocol.io) server that runs
inside the Sketchware Pro Android app itself. There is no external runtime, no desktop
helper and no second process to install: the app hosts an HTTP endpoint implemented with
plain sockets (`McpHttpServer`), dispatches JSON-RPC (`McpServer`) and executes tools
against the same `.sketchware` project data the IDE edits.

Package: `pro.sketchware.mcp.server`

---

## Transport

| Item | Value | Source |
|---|---|---|
| Endpoint | `POST /mcp` | `McpHttpServer` |
| Health probe | `GET /health` (unauthenticated, no project data) | `McpHttpServer` |
| Default address | `127.0.0.1:8765` (loopback) | `McpConfig.DEFAULT_PORT` |
| LAN address | `0.0.0.0:8765` when "bind LAN" is enabled (token mandatory) | `McpHttpServer.start()` |
| Protocol version | `2025-06-18` (default) | `McpServer.DEFAULT_PROTOCOL_VERSION` |
| Accepted versions | `2024-11-05`, `2025-03-26`, `2025-06-18`, `2025-11-25` | `McpServer.SUPPORTED_PROTOCOL_VERSIONS` |
| Content type | `application/json` | `McpHttpServer` |
| Streaming | **Not supported** (no SSE; one JSON response per POST) | `GET /mcp` returns `405` |
| Sessions | **Stateless**: no `Mcp-Session-Id` header is issued or required | `McpHttpServer`, `McpServer` |

`GET /mcp` is rejected with `405 Method Not Allowed`; only `POST /mcp` carries JSON-RPC.
`OPTIONS` is answered with `204` for CORS preflight. Responses include
`MCP-Protocol-Version: 2025-06-18`.

### Handshake

```http
POST /mcp HTTP/1.1
Content-Type: application/json
Authorization: Bearer <token>

{"jsonrpc":"2.0","id":1,"method":"initialize",
 "params":{"protocolVersion":"2025-06-18","capabilities":{},
           "clientInfo":{"name":"my-client","version":"1.0"}}}
```

The server returns `protocolVersion` (negotiated, falling back to `2025-06-18`),
`capabilities` (`tools`, `resources`, `prompts`, `logging`), `serverInfo`
(`sketchware-pro-mcp`) and an `instructions` string. There is no session to keep:
`notifications/initialized` is accepted and answered with `202 Accepted` (empty body);
every subsequent request can be sent independently.

### JSON-RPC methods

Implemented in `McpServer.dispatch()`:

| Method | Purpose |
|---|---|
| `initialize` | Protocol handshake and capability advertisement |
| `notifications/initialized` | Client acknowledgement (notification, no response) |
| `notifications/cancelled` | Cancellation notification (no response) |
| `notifications/progress` | Progress notification (no response) |
| `ping` | Liveness check, returns `{}` |
| `logging/setLevel` | Accepted, returns `{}` (log level is not persisted) |
| `tools/list` | Tool catalogue with name, description, JSON schema and annotations |
| `tools/call` | Invoke a tool (`params.name`, `params.arguments`) |
| `resources/list` | Static resources (see below) |
| `resources/read` | Read one resource by URI |
| `resources/templates/list` | Returns an empty `resourceTemplates` array |
| `prompts/list` | Prompt catalogue |
| `prompts/get` | Render one prompt with arguments |

Unknown methods return JSON-RPC error `-32601`. Batches (JSON arrays) are supported.

---

## Security model

Implemented in `McpAuth`, `McpHttpServer` and `McpRegistry`:

- **Loopback by default.** The server binds `127.0.0.1` unless LAN mode is explicitly
  enabled. `GET /health` is reachable without a token but exposes only server status.
- **Token mandatory for LAN.** `McpHttpServer.start()` refuses to bind a non-loopback
  address when no token is configured. Tokens are 24 random bytes as 48 hex characters
  (`McpConfig.rotateToken()`).
- **Token transport.** `Authorization: Bearer <token>` (case-insensitive scheme) or
  `X-MCP-Token: <token>`. A `?token=` query parameter is accepted **only** as a fallback
  when no header token is present. Comparison is constant-time (`McpAuth.constantTimeEquals`).
  On loopback with no configured token, no token is required.
- **Cross-origin rejection.** Requests with an `Origin` header are only accepted when the
  origin starts with `http://127.0.0.1`, `http://localhost`, `https://127.0.0.1` or
  `https://localhost`. Native MCP clients send no `Origin` and are unaffected.
- **Rate limiting.** Fixed one-minute window per client IP, default 240 requests
  (`McpConfig.DEFAULT_RATE_LIMIT`), enforced with `429` + `Retry-After: 60`.
- **Permission gates.** Tools declare `mutating()` and `buildOperation()`; `McpRegistry`
  rejects them with `permission_denied` unless *Allow writes* / *Allow builds* are enabled
  in settings. Tools cannot bypass the check.
- **Resource limits.** 8 MiB max request body, `Content-Length` required (chunked bodies
  rejected), 64 KiB max headers, 32 concurrent connections, 30 s socket timeout.

---

## Enabling the server

Settings entry: **Settings → AI Provider & MCP** (the entry exists in
`mod.hilal.saif.activities.tools.AppSettings` and opens the AI settings fragment).

The dedicated MCP Server preference screen is **not present in this build yet** (pending
verification). The controls it needs map to `McpConfig`:

| Setting | Key | Default |
|---|---|---|
| Enable server | `enabled` | off |
| Port | `port` | `8765` |
| Bind LAN | `bind_lan` | off |
| Access token | `token` | empty (auto-generated when LAN is enabled) |
| Allow writes | `allow_write` | off |
| Allow builds | `allow_build` | off |
| Rate limit (requests/minute) | `rate_limit` | `240` |

Intended flow: enable the server, copy the token (generate one if needed), keep LAN off
for on-device clients or turn it on to allow other machines on the network (token
mandatory), then point an MCP client at `http://<device>:8765/mcp`. See
[CLIENTS.md](CLIENTS.md).

---

## Tool catalogue

The catalogue is generated at runtime by `McpServerTools.create()`, which merges the
`tools()` lists of the tool groups. 40 tools in this build:

### Server

| Tool | Description |
|---|---|
| `server_status` | Runtime status: address, port, auth mode, permissions, uptime, clients, tool count |
| `server_logs` | Recent MCP log lines (`lines`, 1–200, default 50) |

### Resources and permissions

| Tool | Description |
|---|---|
| `resource_list` | List files under the project resource folder, three levels deep (read-only) |
| `resource_import` | Copy one file (max 8 MB) into the resource folder, extension validated *(mutating)* |
| `resource_delete` | Delete one file inside the resource folder *(mutating)* |
| `permission_list` | List declared Android permissions, flagged against the known catalogue |
| `permission_set` | Replace the permission list after validation and de-duplication *(mutating)* |

### Projects

| Tool | Description |
|---|---|
| `project_list` | List every project with ID, package, names, version, creation date (read-only) |
| `project_get` | Read one project's metadata and registered screens (read-only) |
| `project_create` | Create a project: metadata, directory tree, default settings; fails on a duplicate package *(mutating)* |
| `project_update` | Update name / app name / version; package and project ID are immutable *(mutating)* |
| `project_file_list` | List screens and custom views with Java/XML/activity names, orientation, options (read-only) |
| `project_file_create` | Register a screen or custom view and persist the file list; activity types use the app's `_fragment`, `_bottomdialog_fragment`, `_dialog_fragment` suffixes *(mutating)* |
| `project_file_delete` | Delete a screen or custom view by file, XML or Java name; main activity and last activity are protected *(mutating)* |
| `project_file_read` | Read a text file inside `.sketchware/mysc/<sc_id>` by relative path (1 MB cap, read-only) |

### Views

| Tool | Description |
|---|---|
| `view_list` | List every view of a screen layout in document order, with root id |
| `view_get` | Get one view by id |
| `view_add` | Add a view; parent defaults to the root, index to the end *(mutating)* |
| `view_update` | Change only the supplied design properties of a view *(mutating)* |
| `view_delete` | Delete a view and its descendants; the root view is protected *(mutating)* |

### Events and blocks

| Tool | Description |
|---|---|
| `event_list` | List the event handlers of a Java file |
| `event_add` | Add an event; key is `<target_id>_<event_name>` *(mutating)* |
| `event_delete` | Delete an event and its block logic, by key or target + name *(mutating)* |
| `block_list` | List an event's blocks as BlockBean objects (spec, type, opCode, parameters, next/sub stacks, color) |
| `block_set` | Replace an event's whole block chain *(mutating)* |
| `component_list` | List the components (Intent, Timer, Firebase, …) of a Java file |
| `component_add` | Add a component by type id (1–31); `param1..param3` depend on the type *(mutating)* |
| `component_delete` | Delete a component by id *(mutating)* |

### Libraries

| Tool | Description |
|---|---|
| `library_list` | Library slots (AppCompat, Firebase, AdMob, Maps) with enabled state, IDs, data, Material3 config |
| `library_set` | Enable/disable a slot and set its app ID, data or other fields; `material` toggles the Material3 config in the AppCompat bean *(mutating)* |
| `library_dependencies` | Gradle dependencies injected from the library settings plus local libraries; component-driven ones are resolved at build time |

### Code generation

| Tool | Purpose |
|------|---------|
| `code_generate` | Run Sketchware's own Java/XML generators and write the generated sources |
| `code_list_files` | List generated source files for a project |
| `code_read_file` | Read a generated or project file (4 MiB cap) |
| `code_write_file` | Write a file inside the project's source tree |

### Build

| Tool | Purpose |
|------|---------|
| `build_start` | Start a real `a.a.a.ProjectBuilder` build; returns a build id immediately |
| `build_status` | Poll progress, log tail, success/failure and output path |
| `build_cancel` | Cancel a running build |
| `build_list` | List builds started in this server session |
| `build_apk_path` | Resolve the APK path of the last successful build |

Builds are asynchronous by design: a start call returns at once because a full
`ProjectBuilder` run outlasts most MCP client timeouts.

All ten groups are registered by `McpServerTools.create()`. Run `tools/list` against a
running server to see the authoritative catalogue at runtime.

---

## Resources and prompts

**Resources** (`McpResources`):

| URI | MIME type | Content |
|---|---|---|
| `sketchware://server/info` | `application/json` | Name, protocol version, endpoint, permissions, token requirement |
| `sketchware://server/tools` | `application/json` | Live tool catalogue |
| `sketchware://docs/usage` | `text/markdown` | Short client setup guide |

**Prompts** (`McpPrompts`):

| Prompt | Arguments |
|---|---|
| `build_sketchware_app` | `project_id`, `requirement` |
| `inspect_project` | `project_id` |
| `add_screen` | `project_id`, `screen_name` |

---

## Known limits

- **Builds are asynchronous.** `build_start` returns immediately with a build id and the
  client polls `build_status`, because a full `ProjectBuilder` run takes longer than most
  MCP client timeouts allow.
- **No streaming.** Responses are a single JSON document; no SSE and no server-initiated
  messages.
- **HTTP only.** There is no TLS; use LAN mode only on a trusted network.
- **Localhost only unless LAN is enabled**, and LAN always requires a token.
- **Stateless.** No session IDs, no resumability.
- **Text file reads** via tools are capped at 4 MiB (`ToolSupport.MAX_TEXT_FILE_BYTES`).
- **Rate limited** per client IP (240/min by default).

---

## Unit tests

The Android-free core (`McpRegistry`, `McpAuth`, `McpRateLimiter`, `JsonSchema`,
`McpToolResult`, `McpTool`) has JUnit 4 tests under
`app/src/test/java/pro/sketchware/mcp/server/`:

- `McpRegistryTest` – dispatch, permission gates, duplicate names, catalogue JSON
- `McpAuthTest` – constant-time token comparison, authorization policy, origin check
- `McpRateLimiterTest` – fixed-window limits, per-key counters, reset
- `JsonSchemaTest` – schema builder output

Run them with `./gradlew :app:testDebugUnitTest` (needs the Android SDK for the app
module). Classes that import `android.*` (`McpConfig`, `McpServerContext`,
`McpServerController`, …) are intentionally not unit-tested on the JVM.

What a passing CI run, the shipped APKs and the unit suite actually prove — and what
still needs an on-device check — is recorded in [VERIFICATION.md](VERIFICATION.md).
