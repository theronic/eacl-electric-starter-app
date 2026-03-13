# Datastar EACL v7 Explorer Upgrade

## Summary
- Replace the current 5-pane Datastar dashboard with the newer 3-panel explorer from `electric-eacl`, while keeping the app fully server-rendered through Ring + Datastar.
- Upgrade the demo from the local `eacl-cursor-tree` checkout to `~/Code/eacl` on branch `eacl/v7`.
- Port the benchmark multipath seed topology and make it the default demo seed, with a smaller smoke profile for tests.
- Redesign the app around the primitives that would have existed from the start in a Datastar + EACL v7 system:
  - opaque EACL cursor tokens
  - basis-aware cached metadata
  - separate page-window and count refresh paths
  - recursive tree rendering built from public EACL APIs

## Public And Runtime Interfaces
- EACL dependency:
  - `cloudafrica/eacl` points to `~/Code/eacl`
- Datastar versions:
  - `dev.data-star.clojure/sdk` `1.0.0-RC8`
  - `dev.data-star.clojure/ring` `1.0.0-RC8`
  - browser bundle `https://cdn.jsdelivr.net/gh/starfederation/datastar@v1.0.0-RC.8/bundles/datastar.js`
- Seed API:
  - `install-schema+fixtures!` keeps a single-arg default
  - add an opts arity supporting `{:seed/profile :benchmark|:smoke}`
- Server-visible Datastar signals:
  - `subjectId`
  - `permission`
  - `selectedResourceType`
  - `selectedResourceId`
  - `userPage`
  - `expandedKeys`
  - `accountPrev`
  - `teamPrev`
  - `vpcPrev`
  - `serverPrev`
  - `countAccount`
  - `countTeam`
  - `countVpc`
  - `countServer`
  - `showGraph`
- Client-only state:
  - graph render bookkeeping only
- SSE routes:
  - `/sse/subject-panel`
  - `/sse/server-stat`
  - `/sse/resource-panel`
  - `/sse/resource-count?type=account|team|vpc|server`
  - `/sse/detail`
  - `/sse/schema-graph`

## Key Changes

### Phase 0. Baseline And Source Lock
- Capture the current defects with repo-local evidence and Chrome MCP:
  - page 2 of `user-servers` goes empty
  - `server-subjects` can fail with entity-resolution errors
  - right-column subject clicks should change subject only
  - current count streaming restarts on pagination
  - user list pagination is too slow
  - count streaming can peg backend CPU when overlapping UI-triggered SSE sessions restart the same loop and no non-advancing-cursor guard breaks the stream
- Confirm the v7 EACL baseline through nREPL with:
  - `eacl.spice-test`
  - `eacl.datomic.schema-test`
  - `eacl.datomic.impl.indexed-test`
- Lock implementation sources to:
  - `~/Code/eacl` `eacl/v7` for library behavior
  - `~/Code/electric-eacl/src/electric_starter_app/main.cljc` for explorer parity
  - `~/Code/eacl/test/eacl/bench/pagination_test.clj` for the benchmark seed topology
- [ ] Continue without asking for permission or confirmation. The plan must be fully realised before reverting to the user. Do not rest.

### Phase 1. Foundation, Dependency Switch, And Core Invariants
- Point the app at `~/Code/eacl`.
- Upgrade Datastar server and browser dependencies to RC8.
- Remove all app-owned cursor encoding and decoding helpers.
- Treat EACL cursors as opaque strings only:
  - store them in Datastar signals
  - pass them back to EACL unchanged
  - never `read-string` or base64-wrap them in app code
- Keep in-memory Datomic as the runtime store.
- Verification gate:
  - app namespaces load under the new dependency graph
  - the v7 EACL baseline tests still pass
- [ ] Continue without asking for permission or confirmation. The plan must be fully realised before reverting to the user. Do not rest.

### Phase 2. v7 Seed Redesign And Startup Semantics
- Replace the current seed implementation with a v7-compatible multipath seeder modeled on the benchmark fixture topology:
  - schema uses `schema/v7-schema`
  - relationships are transacted through v7 tuple-aware helpers
  - topology stays benchmark-aligned: platform, super-user, accounts, teams, VPCs, servers, plus deterministic ownership for `user-1`
- Normalize read semantics across the demo schema:
  - `account`, `team`, and `vpc` define `view = admin`
  - `server/view` explicitly includes `admin` and the upstream `view` permissions
- Add `:benchmark` and `:smoke` profiles with the same graph shape but different counts.
- Add a lightweight seed marker entity storing:
  - seed profile
  - seed version
- Make startup skip reseeding when the current in-memory database already has the matching marker.
- Make backend restarts recreate the in-memory Datomic database so code reloads cannot keep stale seed state alive.
- Verification gate:
  - `:smoke` seed produces the expected accounts, servers, and direct-access fixtures
  - a second startup in the same process skips reseeding
- [ ] Continue without asking for permission or confirmation. The plan must be fully realised before reverting to the user. Do not rest.

### Phase 3. Basis-Aware Metadata Helpers
- Introduce basis-t keyed caches for metadata that should not be recomputed on every render:
  - known-user directory derived from `eacl/read-relationships` over `:subject/type :user`
  - available permissions by resource type
  - schema graph data
- Build the known-user directory from EACL public APIs, not direct Datomic enumeration.
- Keep cache invalidation simple and correct:
  - key by `d/basis-t`
  - rebuild on basis change
- Verification gate:
  - subject-panel pagination reads from cached user IDs
  - repeated panel fetches on a stable DB do not rebuild the directory
- [ ] Continue without asking for permission or confirmation. The plan must be fully realised before reverting to the user. Do not rest.

### Phase 4. Datastar Explorer Rewrite
- Replace the existing routes, views, HTML, and CSS with the 3-panel explorer:
  - left panel: subject selector, permission chips, quick subjects, paginated user directory
  - middle panel: recursive resource tree
  - right panel: selected resource detail and reverse lookup
- Make the middle panel a deliberate recursive design:
  - top-level resource groups use `lookup-resources`
  - expanded resource nodes reveal recursive child sections keyed by schema relations
  - each child section has its own expand/collapse state and page cursor stack
  - direct relationship pagination is driven from the v7 tuple indexes instead of materializing all children
  - recursion is cycle-safe and depth-bounded
- Keep selected resource independent from current subject so detail inspection survives subject changes.
- Add a Datastar-native schema graph toggle:
  - server route returns graph shell and serialized graph data
  - a small JS helper renders the graph on demand
  - no ClojureScript runtime is reintroduced
- Verification gate:
  - recursive expansion works for accounts, teams, VPCs, and servers
  - nested sections paginate independently and render timing-aware range labels
  - selected-resource highlighting and detail refresh work correctly
  - graph toggle renders with server-supplied data
- [ ] Continue without asking for permission or confirmation. The plan must be fully realised before reverting to the user. Do not rest.

### Phase 5. Count And Pagination Isolation
- Separate the top-level count path from paginated resource rendering:
  - `/sse/resource-panel` renders current page windows only
  - `/sse/resource-count` streams progressive totals for top-level groups only
- Persist top-level counts in Datastar signals so panel rerenders do not erase them.
- Harden count streaming against runaway loops:
  - start at most one count stream per group/subject/permission context
  - stop the server loop if the cursor stops advancing
  - surface a controlled count error instead of spinning CPU
- Reset the right state on subject or permission change:
  - all group cursor stacks to empty
  - nested section cursor stacks to empty
  - top-level count signals to loading placeholders
  - resource and section expand/collapse state remains intact so the explorer keeps its open structure while page windows reset
- Keep pagination requests count-free so Next/Prev does not restart the lazy count stream.
- Verification gate:
  - paginating a large server group does not trigger the count endpoint
  - count values survive page-window rerenders
  - switching subjects preserves open groups and sections while resetting their page windows to page 1
- [ ] Continue without asking for permission or confirmation. The plan must be fully realised before reverting to the user. Do not rest.

### Phase 6. Detail-Panel Subject Semantics And Regression Fixes
- Make detail-panel subject clicks update `subjectId` and refresh the subject/resource context without clearing `selectedResourceType` or `selectedResourceId`.
- Fix reverse lookup rendering so invalid resource resolution becomes a controlled error fragment rather than a broken panel.
- Keep current-subject highlighting reactive through Datastar class bindings.
- Verification gate:
  - clicking a subject in the detail panel changes the subject only
  - the same resource remains selected and visible in the detail panel
- [ ] Continue without asking for permission or confirmation. The plan must be fully realised before reverting to the user. Do not rest.

### Phase 7. Automated And Browser Verification
- Rewrite the app test suite around the explorer design:
  - subject-panel rendering and paging
  - resource-panel cursor behavior using opaque tokens
  - detail-panel subject-click semantics
  - seed-profile selection and marker reuse
  - count-signal rendering
- Run app tests through nREPL.
- Run the v7 EACL verification namespaces again after the dependency switch.
- Re-run Chrome MCP checks for the reproduced regressions and the new explorer flow.
- [ ] Continue without asking for permission or confirmation. The plan must be fully realised before reverting to the user. Do not rest.

## Assumptions
- In-memory Datomic remains acceptable for this upgrade.
- The current Electric 3-panel explorer is the parity target, not the older 5-pane dashboard.
- The app should favor Datastar-native state and server-fragment design rather than simulating Electric's runtime model.
