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
`tools()` lists of the tool groups. Tools in this build:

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

Not yet implemented in this build (`ProjectTools` is referenced by `McpServerTools` but
is not present in this checkout).

### Views

Not yet implemented in this build (`ViewTools`).

### Events and blocks

Not yet implemented in this build (`LogicTools`).

### Libraries

Not yet implemented in this build (`LibraryTools`).

### Code generation

Not yet implemented in this build (`CodeTools`).

### Build

Not yet implemented in this build (`BuildTools`). Builds are designed to be asynchronous:
a start call returns immediately and the client polls status (planned tool names
`build_start` / `build_status`; pending verification until the group lands).

Other agents are adding the missing groups; run `tools/list` against a running server to
see the authoritative catalogue.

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

- **Builds are asynchronous.** Build tools are not in this build yet; when they land, a
  start call returns immediately and the client polls status (`build_start` /
  `build_status`, pending verification).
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
