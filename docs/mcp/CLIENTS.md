# Connecting MCP clients to Sketchware Pro

The embedded server listens on `http://127.0.0.1:8765/mcp` by default
(`POST /mcp`, JSON-RPC 2.0 over HTTP). It is **stateless** – no session ID is needed –
and speaks MCP protocol version `2025-06-18` (also accepts `2024-11-05`, `2025-03-26`,
`2025-11-25`).

Replace `127.0.0.1` with the device IP when LAN mode is enabled, and `<token>` with the
token shown in Sketchware Pro settings. The token is sent as a bearer header:

```
Authorization: Bearer <token>
```

`X-MCP-Token: <token>` works too. A `?token=` query parameter is accepted only when no
header token is present (fallback for simple clients) – prefer the header.

> On loopback with no token configured, the header can be omitted. LAN mode always
> requires a token.

## Which address to use

`127.0.0.1` only works for clients running **on the same Android device** (for example a
Termux-hosted OpenCode session). A client on a laptop, desktop or another machine must:

1. Enable **Allow LAN access** in Sketchware Pro → Settings → MCP Server.
2. Generate a token (mandatory in LAN mode).
3. Use `http://<phone-lan-ip>:8765/mcp` in the client config.

The settings screen shows the exact endpoint to copy.

---

## OpenCode

`opencode.json` (project root or `~/.config/opencode/opencode.json`):

```json
{
  "$schema": "https://opencode.ai/config.json",
  "mcp": {
    "sketchware": {
      "type": "remote",
      "url": "http://127.0.0.1:8765/mcp",
      "headers": {
        "Authorization": "Bearer <token>"
      }
    }
  }
}
```

Restart OpenCode and check that `sketchware` appears in the MCP server list.

---

## Claude Code

CLI:

```bash
claude mcp add --transport http sketchware http://127.0.0.1:8765/mcp \
  --header "Authorization: Bearer <token>"
```

Equivalent JSON (`.mcp.json` in the project, or the user-level config):

```json
{
  "mcpServers": {
    "sketchware": {
      "type": "http",
      "url": "http://127.0.0.1:8765/mcp",
      "headers": {
        "Authorization": "Bearer <token>"
      }
    }
  }
}
```

Verify with `claude mcp list` and `/mcp` inside a session.

---

## Codex

`~/.codex/config.toml`:

```toml
[mcp_servers.sketchware]
url = "http://127.0.0.1:8765/mcp"
http_headers = { Authorization = "Bearer <token>" }
```

Alternatively keep the token out of the file and use the environment variable form
shown by the in-app usage guide:

```toml
[mcp_servers.sketchware]
url = "http://127.0.0.1:8765/mcp"
bearer_token_env_var = "SKETCHWARE_MCP_TOKEN"
```

Start Codex with `SKETCHWARE_MCP_TOKEN=<token>` exported.

---

## Hermes / any generic JSON-RPC client

No SDK is required – the server is plain HTTP. Every request needs
`Content-Type: application/json` and a `Content-Length` (curl adds it automatically).

### 1. Initialize

```bash
curl -s http://127.0.0.1:8765/mcp \
  -H 'Content-Type: application/json' \
  -H 'Authorization: Bearer <token>' \
  -d '{
    "jsonrpc": "2.0",
    "id": 1,
    "method": "initialize",
    "params": {
      "protocolVersion": "2025-06-18",
      "capabilities": {},
      "clientInfo": { "name": "curl", "version": "1.0" }
    }
  }'
```

Expected (abridged):

```json
{
  "jsonrpc": "2.0",
  "id": 1,
  "result": {
    "protocolVersion": "2025-06-18",
    "capabilities": { "tools": {}, "resources": {}, "prompts": {}, "logging": {} },
    "serverInfo": { "name": "sketchware-pro-mcp", "title": "Sketchware Pro MCP Server", "version": "1.0.0" },
    "instructions": "..."
  }
}
```

Optionally send the acknowledgement notification. Notifications have **no `id`** and the
server answers `HTTP 202 Accepted` with an empty body:

```bash
curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8765/mcp \
  -H 'Content-Type: application/json' \
  -H 'Authorization: Bearer <token>' \
  -d '{"jsonrpc":"2.0","method":"notifications/initialized"}'
# 202
```

### 2. List tools

```bash
curl -s http://127.0.0.1:8765/mcp \
  -H 'Content-Type: application/json' \
  -H 'Authorization: Bearer <token>' \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/list"}'
```

The result contains `tools[]` with `name`, `description`, `inputSchema` and
`annotations` (`readOnlyHint`, `destructiveHint`, `idempotentHint`, `openWorldHint`).

### 3. Call a tool

```bash
curl -s http://127.0.0.1:8765/mcp \
  -H 'Content-Type: application/json' \
  -H 'Authorization: Bearer <token>' \
  -d '{
    "jsonrpc": "2.0",
    "id": 3,
    "method": "tools/call",
    "params": { "name": "server_status", "arguments": {} }
  }'
```

The result is an MCP `CallToolResult`:

```json
{
  "jsonrpc": "2.0",
  "id": 3,
  "result": {
    "content": [{ "type": "text", "text": "..." }],
    "isError": false,
    "structuredContent": { "...": "..." }
  }
}
```

On tool failure `isError` is `true` and `_meta.errorCode` carries the code
(`unknown_tool`, `permission_denied`, `invalid_arguments`, `tool_failed`).

### 4. Read a resource

```bash
curl -s http://127.0.0.1:8765/mcp \
  -H 'Content-Type: application/json' \
  -H 'Authorization: Bearer <token>' \
  -d '{"jsonrpc":"2.0","id":4,"method":"resources/read",
       "params":{"uri":"sketchware://server/info"}}'
```

### Error shapes

HTTP-level errors (bad auth, wrong origin, rate limit, oversized body) return an
HTTP status (`401`, `403`, `429`, `413`, …) with a JSON-RPC style body:

```json
{ "jsonrpc": "2.0", "id": null,
  "error": { "code": -32000, "message": "Missing or invalid MCP access token" } }
```

Protocol errors return `200` with an `error` object: `-32700` parse error,
`-32600` invalid request, `-32601` method not found, `-32602` invalid params,
`-32603` internal error.

---

## Verify it works

Run these against a running server, in order:

```bash
# 1. Health probe - no token needed, returns server status
curl -s http://127.0.0.1:8765/health
# {"status":"ok","name":"sketchware-pro-mcp","protocolVersion":"2025-06-18",
#  "tools":N,"authRequired":false,"uptimeSeconds":N}

# 2. Initialize - must echo protocolVersion and serverInfo.name
curl -s http://127.0.0.1:8765/mcp \
  -H 'Content-Type: application/json' \
  -H 'Authorization: Bearer <token>' \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"curl","version":"1.0"}}}'

# 3. Tool catalogue - must contain server_status
curl -s http://127.0.0.1:8765/mcp \
  -H 'Content-Type: application/json' \
  -H 'Authorization: Bearer <token>' \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/list"}'

# 4. Tool call - server_status returns a structured status object
curl -s http://127.0.0.1:8765/mcp \
  -H 'Content-Type: application/json' \
  -H 'Authorization: Bearer <token>' \
  -d '{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"server_status","arguments":{}}}'
```

What a correct run looks like:

- Step 1 returns `"status":"ok"` and the same protocol version the client uses.
- Step 2 returns `result.serverInfo.name == "sketchware-pro-mcp"`.
- Step 3 returns a non-empty `result.tools` array including `server_status`.
- Step 4 returns `result.isError == false` and a `structuredContent` object with
  `running`, `address`, `port`, `allowWrites`, `allowBuilds`.

Common failures:

| Symptom | Cause |
|---|---|
| `401` "Missing or invalid MCP access token" | Wrong/missing bearer token |
| `403` "Cross-origin browser requests are not allowed" | `Origin` header from a non-loopback page |
| `429` "Rate limit exceeded" | More than the configured requests/minute (default 240) |
| `405` | Using `GET /mcp` – use `POST` |
| Connection refused | Server not running, or wrong port/host |
