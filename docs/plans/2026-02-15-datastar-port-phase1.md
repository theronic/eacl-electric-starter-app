# Plan: Rebuild EACL UI with Datastar (Phase 1)

**Goal**: Get a basic Datastar app that starts Mount components, seeds the DB, serves an HTML page, calls `eacl/lookup-resources` for a hardcoded user, and shows the raw result.

## 1. Update `deps.edn`

**Remove**: `com.hyperfiddle/electric`, `org.clojure/clojurescript`, `thheller/shadow-cljs` (from `:dev`), `:build` alias, `:prod` alias

**Add**:
- `hiccup/hiccup {:mvn/version "2.0.0"}` - HTML templating
- `dev.data-star.clojure/sdk {:mvn/version "1.0.0-RC7"}` - Datastar SSE API
- `dev.data-star.clojure/ring {:mvn/version "1.0.0-RC7"}` - Ring SSE adapter

**Keep**: ring, logback, mount, datomic/peer, cloudafrica/eacl, clojure, missionary (transitive via EACL/datomic-contrib)

```clojure
{:deps {org.clojure/clojure            {:mvn/version "1.12.0"}
        ring/ring                      {:mvn/version "1.11.0"}
        ch.qos.logback/logback-classic {:mvn/version "1.4.14"}
        mount/mount                    {:mvn/version "0.1.23"}
        com.datomic/peer               {:mvn/version "1.0.6733"}
        cloudafrica/eacl               {:local/root "/Users/petrus/code/eacl-cursor-tree"}
        hiccup/hiccup                  {:mvn/version "2.0.0"}
        dev.data-star.clojure/sdk      {:mvn/version "1.0.0-RC7"}
        dev.data-star.clojure/ring     {:mvn/version "1.0.0-RC7"}}
 :paths ["src" "resources"]
 :aliases {:dev  {:extra-paths ["src-dev"]
                  :extra-deps  {nrepl/nrepl {:mvn/version "1.3.0"}}}
           :test {:extra-paths ["test"]}}}
```

## 2. Delete files

| File | Reason |
|------|--------|
| `shadow-cljs.edn` | No ClojureScript |
| `src-build/` (entire dir) | No shadow-cljs build |
| `src-prod/` (entire dir) | Replaced by simpler server |
| `src/electric_starter_app/main.cljc` | Electric components, replaced |
| `src/electric_starter_app/data/count.clj` | Requires `hyperfiddle.electric3`, unused without main.cljc |
| `resources/public/electric_starter_app/index.dev.html` | Replaced |
| `resources/public/electric_starter_app/index.prod.html` | Replaced |
| `Dockerfile` | Not needed for Phase 1 |
| `fly.toml` | Not needed for Phase 1 |

## 3. Keep unchanged

| File | Why |
|------|-----|
| `src/electric_starter_app/eacl.clj` | Mount state for `acl` + spice-object helpers |
| `src/electric_starter_app/data/config.clj` | Mount state for `conn` |
| `src/electric_starter_app/data/seed.clj` | DB seeding |
| `src/electric_starter_app/data/globals.clj` | `!db` atom |
| `src/electric_starter_app/data/datomic_contrib.clj` | Used by config.clj for `init-taker!` |
| `src/electric_starter_app/play.clj` | REPL exploration |
| `resources/public/electric_starter_app/index.css` | Styles |

## 4. Create new files

### 4a. `src/electric_starter_app/server.clj` - HTTP server + startup

Entrypoint that:
1. Starts Mount (`conn`, `acl`)
2. Seeds database via `seed/install-schema+fixtures!`
3. Starts Ring/Jetty on port 8088

Ring middleware stack:
- `wrap-params` (parse query params - needed for Datastar signals)
- `wrap-resource` (serve static files from `public/electric_starter_app`)
- `wrap-content-type` (MIME types)
- Route handler

### 4b. `src/electric_starter_app/routes.clj` - Ring handler + SSE

Simple route dispatch:
- `GET /` -> serve `index.html`
- `GET /sse/resources` -> SSE endpoint

SSE endpoint flow:
1. Parse `user-id` from query params (Datastar sends signals as `datastar` query param on GET)
2. Get `(d/db conn)`
3. Call `eacl/lookup-resources` with `{:subject (->user user-id), :permission :view, :resource/type :server, :limit 50}`
4. Hydrate results with `d/pull-many`
5. Render HTML fragment with `views/resource-list-fragment`
6. Send via `d*/patch-elements!` then `d*/close-sse!`

Key imports:
```clojure
[starfederation.datastar.clojure.api :as d*]
[starfederation.datastar.clojure.adapter.ring :as ring-gen]
```

SSE handler pattern:
```clojure
(defn sse-handler [request]
  (ring-gen/->sse-response request
    {ring-gen/on-open
     (fn [sse-gen]
       ;; query, render, send, close
       (d*/patch-elements! sse-gen html-str)
       (d*/close-sse! sse-gen))}))
```

### 4c. `src/electric_starter_app/views.clj` - Hiccup fragments

Pure functions that return HTML strings for Datastar to patch.

- `resource-list-fragment [servers cursor page-count]` - renders `<div id="resource-list">` with a `<ul>` of servers
- `error-fragment [message]` - renders `<div id="resource-list">` with error message
- Reuse `truncate-cursor` from main.cljc

Uses `hiccup2.core/html` (auto-escaping) wrapped in `str` for `patch-elements!`.

### 4d. `resources/public/electric_starter_app/index.html` - Static HTML

```html
<!DOCTYPE html>
<html>
<head>
  <meta charset="utf-8"/>
  <title>EACL: Datastar Demo</title>
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <link rel="stylesheet" href="/index.css" type="text/css"/>
  <script type="module"
    src="https://cdn.jsdelivr.net/gh/starfederation/[email protected]/bundles/datastar.js">
  </script>
</head>
<body>
  <h1>EACL: Datastar Demo</h1>
  <div data-signals:user-id="'user-1'">
    <div id="resource-list" data-init="@get('/sse/resources')">
      <p>Loading...</p>
    </div>
  </div>
</body>
</html>
```

Flow: page loads -> Datastar init -> `@get('/sse/resources')` sends GET with signals as query params -> server renders fragment -> Datastar morphs `#resource-list`

### 4e. `src-dev/dev.clj` - replaces `dev.cljc`

Simple REPL entrypoint:
```clojure
(ns dev
  (:require [electric-starter-app.server :as server]))

(defonce !server (atom nil))

(defn -main [& args]
  (reset! !server (server/-main)))

(defn stop! []
  (when-let [s @!server] (.stop s) (reset! !server nil)))
```

Delete `src-dev/dev.cljc`. Keep `src-dev/user.clj` as-is (just loads dev).

## 5. Signal handling detail

Datastar `@get('/sse/resources')` sends all signals as query params. The `datastar` query parameter contains JSON like `{"userId":"user-1"}`. The SDK's `d*/get-signals` extracts this. For Phase 1, we can also just read `user-id` from the query params directly as a fallback.

## 6. Implementation order

1. Update `deps.edn`
2. Delete files listed in step 2
3. Delete `src-dev/dev.cljc`
4. Create `views.clj` (pure functions, no dependencies on new code)
5. Create `routes.clj` (SSE handler)
6. Create `server.clj` (Jetty startup)
7. Create `index.html`
8. Create `src-dev/dev.clj`
9. Start nREPL: `cd /Users/petrus/Code/eacl-datastar && clojure -A:dev -M -m nrepl.cmdline --port 0`
10. Eval `(dev/-main)` to start server, seed DB, verify at http://localhost:8088

## 7. Verification

1. Start nREPL with `:dev` alias
2. `(dev/-main)` - should log Mount startup, seeding progress, Jetty start
3. Open http://localhost:8088 in browser
4. Page should load with "Loading..." then SSE fires and patches in server list
5. Check browser DevTools Network tab for SSE connection to `/sse/resources`
6. Verify the response contains `event: datastar-patch-elements` with HTML fragment
7. The fragment should show ~50 servers with names and EACL IDs

## Key files reference

| Existing file | Used for |
|---|---|
| `src/electric_starter_app/eacl.clj:7-10` | `acl` Mount state, `make-client` |
| `src/electric_starter_app/eacl.clj:13-20` | `->user`, `->server` etc helpers |
| `src/electric_starter_app/data/config.clj:20-29` | `conn` Mount state |
| `src/electric_starter_app/data/seed.clj:96-226` | `install-schema+fixtures!` |
| `src/electric_starter_app/main.cljc:16-19` | `truncate-cursor` (move to views.clj) |
| `src/electric_starter_app/main.cljc:28-43` | `try-lookup-resources` pattern (reuse in routes.clj) |
