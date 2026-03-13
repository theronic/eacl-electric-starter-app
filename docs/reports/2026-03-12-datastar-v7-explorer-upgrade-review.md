# Review Of The Datastar v7 Explorer Upgrade Plan

Plan under review: [2026-03-12-datastar-v7-explorer-upgrade.md](../plans/2026-03-12-datastar-v7-explorer-upgrade.md)

## Executive Judgment

The plan has the correct destination but is still too coarse to implement safely. It identifies the right subsystems, but it does not yet redesign them as if Datastar server-fragment rendering and EACL v7 tuple-backed pagination had been the original assumptions.

The main risk is a partial rewrite that copies the Electric shape without introducing the cleaner boundaries Datastar needs.

## Findings

### 1. The plan does not separate top-level counts from paginated resource windows strongly enough

The current bug is not just "count restarts on pagination." The architectural problem is that the current app treats count streaming and page-window rendering as one unit of refresh. If the revised implementation keeps one shared render path, pagination and tree expansion will continue to retrigger count work.

**Recommendation**

- Define separate responsibilities:
  - one route renders resource-tree page windows
  - one route streams top-level counts
  - counts live in Datastar signals so panel rerenders do not erase them

### 2. The plan under-specifies the recursive tree model

The target UI is not a flat grouped browser. The Electric explorer uses top-level permission-based resource groups plus recursive `read-relationships` expansion with cycle avoidance and depth limits. Without that explicitly in the plan, an implementer could deliver a grouped list that is visually similar but behaviorally incomplete.

**Recommendation**

- Make recursive tree expansion part of the core implementation contract:
  - top-level groups use `lookup-resources`
  - expanded resource nodes use `read-relationships`
  - recursion is bounded and cycle-safe

### 3. The subject directory redesign is still too vague

The current user-list bug is not merely about replacing a Datomic query. The elegant design is a basis-aware directory cache derived from EACL public APIs. Without a cache boundary, every render will continue to traverse the relationship graph and sort thousands of IDs.

**Recommendation**

- Require a basis-t keyed cache for:
  - known-user directory
  - available permissions
  - schema graph data

### 4. The cursor model needs an explicit rule

The current app wraps cursors in app-level EDN/Base64, while v7 already exposes opaque cursor tokens. If the rewrite keeps any app-owned cursor serialization, it will recreate the same class of pagination bugs and leak library internals into the UI layer.

**Recommendation**

- State a strict rule:
  - app code treats cursors as opaque strings only
  - no EDN decode/encode helpers remain in routes or views

### 5. The plan does not define the right Datastar state boundary

Datastar has a different tradeoff surface than Electric. The elegant redesign is to keep only durable UI intent in server-visible signals and keep everything else local or derived. The current draft says little about which state must be sent back to the server.

**Recommendation**

- Split state explicitly into:
  - server-visible signals: subject, permission, selected resource, current page cursors, expanded tree keys, count values
  - client-only state: cosmetic graph-load bookkeeping

### 6. The schema graph work is underspecified

The plan says "add the schema graph toggle" but does not define how it should work without Electric/CLJS. That invites a weak substitute. The clean Datastar-native version is a static fragment plus a tiny JS helper with explicit graph data injection.

**Recommendation**

- Define the graph implementation as:
  - server route returns graph shell and data
  - a small browser helper renders the graph on demand
  - no ClojureScript runtime is reintroduced

### 7. Phase ordering is still slightly off

The current ordering puts bug fixes after the UI rewrite, but several bug fixes are actually architectural constraints that should shape the rewrite itself, especially cursor opacity, count isolation, and subject-selection semantics.

**Recommendation**

- Fold those bug fixes into the redesign phases:
  - pagination/count isolation during route design
  - subject-selection semantics during detail-panel design
  - user-directory performance during data-helper design

### 8. Verification needs stronger gates

The draft ends with generic verification. The scope here needs phase-specific gates to keep the implementation from drifting.

**Recommendation**

- Add gates after each major phase:
  - dependency switch verified by v7 EACL tests
  - seed verified by smoke profile assertions
  - UI rewrite verified by app tests
  - browser regression checks for the reproduced bugs

## Recommended Upgrades To The Plan

1. Separate count streaming from page-window rendering and persist count values in Datastar signals.
2. Make recursive, cycle-safe tree expansion a non-optional parity requirement.
3. Introduce basis-aware caches for user directory, permissions, and graph data.
4. Ban app-owned cursor serialization and use v7 opaque cursors end to end.
5. Define the Datastar signal boundary explicitly.
6. Specify the schema graph as a small JS helper plus server-supplied data.
7. Move architectural bug fixes into the rewrite phases rather than treating them as cleanup.
8. Add phase gates that can be verified immediately.

## Conclusion

The plan becomes implementable once it treats the Datastar app as a server-driven explorer whose foundational primitives are:

- opaque EACL cursors
- basis-aware cached metadata
- separate count and page-window refresh paths
- recursive tree rendering from public EACL APIs

That is the version of this design that would have emerged naturally if Datastar and EACL v7 had been the starting assumptions.
