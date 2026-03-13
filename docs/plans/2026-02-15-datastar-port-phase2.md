# Plan: Complete Datastar Port (Phase 2) — 5-Pane EACL Dashboard

**Goal**: Replicate the original Electric Clojure 5-pane dashboard in Datastar, with selection cascading and cursor pagination.

## Original UI (from deleted `main.cljc`)

5-column grid:
1. **UserList** — all users with accounts, offset pagination, click → set userId
2. **UserAccountList** — accounts the user can `:view`, cursor pagination, click → set accountId
3. **UserServerList** — servers the user can `:view`, cursor pagination, click → set serverId
4. **AccountServerList** — servers the account can `:view`, cursor pagination, click → set serverId
5. **LookupSubjects** — users who can `:view` the selected server (reverse lookup)

Selection cascading: user→(accounts, servers); account→(account-servers); server→(subjects)

## Datastar Architecture

### Signals (client-side state — selection only)

```
$userId    = 'user-1'   — selected user EACL ID
$accountId = ''         — selected account EACL ID (empty = none)
$serverId  = ''         — selected server EACL ID (empty = none)
```

### Cursor pagination strategy

Cursors are passed as **query params in `@get()` URLs**, not signals. Each SSE response renders pagination buttons with the cursor values baked into the URL. This avoids signal complexity.

- `cursor` param: current page cursor (absent = first page)
- `prev` param: base64-encoded EDN vector of previous cursors (for back navigation)
- "First Page" button: `@get('/sse/endpoint')` (no cursor params)
- "Next Page" button: server renders it with `cursor=NEXT&prev=BASE64([...old, current])`
- "Prev Page" button: server renders it with `cursor=POPPED&prev=BASE64(rest-of-stack)`

### Cascading via `data-on-click`

Each clickable item's `data-on-click` explicitly:
1. Updates the relevant signal
2. Triggers `@get` for all dependent panels

Example user click:
```html
<li data-on-click="$userId='user-5'; @get('/sse/user-accounts'); @get('/sse/user-servers')"
    data-class:selected="$userId == 'user-5'">
```

Example account click:
```html
<li data-on-click="$accountId='acct-99'; @get('/sse/account-servers')"
    data-class:selected="$accountId == 'acct-99'">
```

Example server click (from panel 3 or 4):
```html
<li data-on-click="$serverId='srv-42'; @get('/sse/server-subjects')"
    data-class:selected="$serverId == 'srv-42'">
```

## SSE Endpoints

### 1. `GET /sse/users` — Panel 1
- Reads: `page` query param (default 1), signals (for `$userId` highlight)
- Query: `lookup-users-with-accounts` (Datomic relationship query) + offset pagination
- Renders: `#panel-users` fragment with clickable user list + pagination buttons

### 2. `GET /sse/user-accounts` — Panel 2
- Reads: `$userId` signal, `cursor`/`prev` query params
- Query: `eacl/lookup-resources {:subject (->user userId), :permission :view, :resource/type :account, :cursor cursor, :limit 50}`
- Count: `eacl/count-resources` for total
- Renders: `#panel-user-accounts` fragment + pagination buttons

### 3. `GET /sse/user-servers` — Panel 3
- Reads: `$userId` signal, `cursor`/`prev` query params
- Query: `eacl/lookup-resources {:subject (->user userId), :permission :view, :resource/type :server, :cursor cursor, :limit 50}`
- Renders: `#panel-user-servers` fragment + pagination buttons

### 4. `GET /sse/account-servers` — Panel 4
- Reads: `$accountId` signal, `cursor`/`prev` query params
- Query: `eacl/lookup-resources {:subject (->account accountId), :permission :view, :resource/type :server, :cursor cursor, :limit 50}`
- Count: `eacl/count-resources` for total
- Renders: `#panel-account-servers` fragment + pagination buttons

### 5. `GET /sse/server-subjects` — Panel 5
- Reads: `$serverId` signal
- Query: `eacl/lookup-subjects {:subject/type :user, :permission :view, :resource (->server serverId)}`
- Renders: `#panel-server-subjects` fragment

## Files to Modify

### `routes.clj` — Add 5 SSE endpoints + helper fns

Add from original `main.cljc`:
- `try-lookup-resources` (lines 28-43) — wraps lookup-resources with timing + error handling
- `lookup-users-with-accounts` (lines 363-369) — finds all users with account relations
- `spice-object->entity` (lines 352-357) — converts EACL spice-object → Datomic entity
- `count-servers` (lines 586-590) — total server count
- Signal parsing helper — read `$userId`, `$accountId`, `$serverId` from Datastar's `datastar` query param (JSON)
- Cursor encoding/decoding helpers — base64 EDN for cursor stacks

New SSE handler functions:
- `sse-users-handler` — Panel 1 (offset pagination)
- `sse-user-accounts-handler` — Panel 2 (cursor pagination)
- `sse-user-servers-handler` — Panel 3 (cursor pagination)
- `sse-account-servers-handler` — Panel 4 (cursor pagination)
- `sse-server-subjects-handler` — Panel 5 (no pagination)

Update `handler` fn to route all 5 endpoints.

Remove: `sse-resources-handler` (replaced by per-panel handlers)

### `views.clj` — Add per-panel fragment renderers

Each panel needs a fragment function. Common patterns extracted:
- `cursor-pagination-buttons` — renders First/Prev/Next buttons with cursor params baked in
- `panel-header` — renders h2 with count + timing info

New fragment functions:
- `users-panel [users page selected-user-id]` → `#panel-users`
- `user-accounts-panel [accounts cursor prev-cursors total-count time selected-account-id user-id]` → `#panel-user-accounts`
- `user-servers-panel [servers cursor prev-cursors time selected-server-id user-id]` → `#panel-user-servers`
- `account-servers-panel [servers cursor prev-cursors total-count time selected-server-id account-id]` → `#panel-account-servers`
- `server-subjects-panel [subjects selected-user-id server-id]` → `#panel-server-subjects`

Remove: `resource-list-fragment`, `error-fragment` (replaced)

Keep: `truncate-cursor`

### `index.html` — 5-column grid layout with signals

```html
<body>
  <h1>EACL: Datastar Demo</h1>
  <h2 id="total-count">Loading...</h2>

  <div data-signals:user-id="'user-1'"
       data-signals:account-id="''"
       data-signals:server-id="''"
       style="display: grid; grid-template-columns: 1fr 1fr 1fr 1fr 1fr; overflow: hidden;">

    <div id="panel-users" style="min-width:0; overflow:hidden"
         data-init="@get('/sse/users')">
      <p>Loading users...</p>
    </div>

    <div id="panel-user-accounts" style="min-width:0; overflow:hidden"
         data-init="@get('/sse/user-accounts')">
      <p>Loading accounts...</p>
    </div>

    <div id="panel-user-servers" style="min-width:0; overflow:hidden"
         data-init="@get('/sse/user-servers')">
      <p>Loading servers...</p>
    </div>

    <div id="panel-account-servers" style="min-width:0; overflow:hidden"
         data-init="@get('/sse/account-servers')">
      <p>Select an account...</p>
    </div>

    <div id="panel-server-subjects" style="min-width:0; overflow:hidden"
         data-init="@get('/sse/server-subjects')">
      <p>Select a server...</p>
    </div>
  </div>
</body>
```

### `index.css` — Add selection highlight

```css
.selected { background-color: yellow; }
```

### `server.clj` — No changes needed

### `eacl.clj` — Need `->account`, `->server` imported in routes.clj

Already has all helpers. Just update `routes.clj` require to import `->account`, `->server`.

## Implementation Order

1. Add `org.clojure/data.json` to `deps.edn`
2. Add helper functions to `routes.clj` (try-lookup-resources, lookup-users-with-accounts, spice-object->entity, count-servers, signal parsing, cursor encoding)
3. Add all 5 view fragment functions to `views.clj` (with cursor-pagination-buttons helper)
4. Add all 5 SSE handler functions to `routes.clj`
5. Update `handler` routing in `routes.clj`
6. Update `index.html` with 5-panel grid + signals
7. Update `index.css` with `.selected` class
8. Reload in REPL, test each panel

## Signal Parsing Detail

Datastar `@get('/sse/user-servers')` sends signals as a `datastar` query param containing JSON:
```json
{"userId":"user-1","accountId":"","serverId":""}
```

Helper to parse:
```clojure
(defn parse-signals [ring-request]
  (when-let [ds (get-in ring-request [:params "datastar"])]
    (json/read-str ds :key-fn keyword)))
```

Requires adding `org.clojure/data.json` to `deps.edn`.

## Cursor Encoding Detail

EACL cursors are opaque Clojure maps like `{:path-index 0, :resource-id 17592186045463}`. To pass through URLs:

```clojure
(defn encode-cursor [cursor]
  (when cursor
    (.encodeToString (java.util.Base64/getUrlEncoder) (.getBytes (pr-str cursor) "UTF-8"))))

(defn decode-cursor [s]
  (when (and s (seq s))
    (read-string (String. (.decode (java.util.Base64/getUrlDecoder) s) "UTF-8"))))
```

Cursor stack = vector of encoded cursor strings, itself base64-encoded.

## Verification

1. `(require 'electric-starter-app.routes :reload)` in REPL
2. Refresh http://localhost:8089
3. All 5 panels load with data
4. Click a user in Panel 1 → Panels 2, 3 update with that user's accounts/servers
5. Click an account in Panel 2 → Panel 4 updates with that account's servers
6. Click a server in Panel 3 or 4 → Panel 5 shows subjects who can view it
7. Pagination: "Next Page" in any cursor-paginated panel → shows next 50 results
8. Pagination: "First Page" → returns to first page
9. "Select Super User" button → switches to super-user (who can see all ~375k servers)

## Key files reference

| File | Role |
|---|---|
| `src/electric_starter_app/routes.clj` | All SSE handlers, EACL queries, signal parsing |
| `src/electric_starter_app/views.clj` | All Hiccup fragment renderers |
| `resources/public/electric_starter_app/index.html` | 5-panel grid, signals, data-init |
| `src/electric_starter_app/eacl.clj` | `->user`, `->account`, `->server` helpers (unchanged) |
| `src/electric_starter_app/data/seed.clj` | Data model reference (unchanged) |
