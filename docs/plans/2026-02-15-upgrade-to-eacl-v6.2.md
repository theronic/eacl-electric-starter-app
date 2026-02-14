# Plan: Upgrade electric-eacl to EACL v6.2

## Current State

### Branches
- `main` and `eacl/v7` point to the **same commit** (`09df4e0`)
- Both have v7-specific committed code (commits `9f309a5`, `00f697a`, `09df4e0`)
- **Uncommitted working tree** has v6 functions alongside v7, with v6 paths active and v7 commented out
- Remote `github/eacl/v7` tracks the v7 branch

### Working Tree (uncommitted)
| File | Change |
|------|--------|
| `deps.edn` | Minor (already points to `eacl-cursor-tree` local dep) |
| `data/config.clj` | Minor comment/formatting; has stale `:eacl/type` query in comment block |
| `data/count.clj` | **New file** - cursor-based pagination counting via Missionary |
| `data/seed.clj` | Added dual v6/v7 functions; `install-schema+fixtures!` uses v6 path |
| `main.cljc` | Major refactoring: `timed-fn`, `counting` integration, `LookupSubjects` db param, `v6-` prefixed functions |
| `play.clj` | **New file** - REPL playground (untracked) |

### EACL v6.2 (`eacl-cursor-tree`)
- Local dep at `/Users/petrus/code/eacl-cursor-tree` - confirmed in good state
- v6 `Relationship`: 3 args `[subject relation-name resource]` -> single map
- v7 `Relationship`: 4 args `[db subject relation-name resource]` -> vector of maps
- `make-client` API unchanged: `(make-client conn {:entity->object-id fn, :object-id->ident fn})`
- `write-schema!` now accepts SpiceDB DSL strings (new in v6.2)

### Datomic
- Pro v1.0.7394 transactor running at `localhost:4380` (dev protocol, H2 storage)
- `config.clj` defaults to `datomic:mem://electric-eacl` — correct for testing
- `:eacl/type` is an outdated attribute (not v7-specific, just unused) — remove references

---

## Branching Approach

```
6206bcc  initial EACL commit
   |
9f309a5  v7 breaking changes (:resource/type -> :eacl/type, :entity/id -> :eacl/id)
   |
00f697a  v7 make-client & Permission syntax
   |
09df4e0  v7 fixture rearrangement          <-- main, eacl/v7 (HEAD)
   |
xxxxxxx  commit WIP (v6+v7 dual code)      <-- eacl/v7 (after Step 1)
   |
   +--- eacl/v6.2                           <-- branch here (Step 2)
         |
       yyyyyyy  clean up: remove v7, add SpiceDB DSL schema
```

`main` stays at `09df4e0`. It's the last clean shared ancestor. Both `eacl/v7` and `eacl/v6.2` diverge from it. When v6.2 testing is done, we can decide what `main` should track.

---

## Steps

### Step 1: Commit WIP to `eacl/v7`

Commit entire working tree to preserve v7 exploration:
- Stage all modified and new files (`deps.edn`, `config.clj`, `count.clj`, `seed.clj`, `main.cljc`, `play.clj`)
- Commit message: `WIP: v6+v7 dual code paths, count.clj, timed-fn, play.clj`
- Push to `github/eacl/v7`

This is a WIP save — the commit contains v6 compatibility shims that don't belong on a v7 branch long-term, but it preserves all exploratory work.

### Step 2: Create `eacl/v6.2` branch

```
git checkout -b eacl/v6.2
```

Branch from the WIP commit (not from an older commit). Rationale: the working tree has useful v6-ready refactoring (`timed-fn`, `count.clj`, `LookupSubjects` db param, formatting cleanups). Starting from `6206bcc` and porting these over piecemeal would be more error-prone than starting here and removing v7 code.

### Step 3: Clean up v7-only code

#### `data/seed.clj`

**Remove** these v7-only functions entirely:
- `v7-make-relationship-fixtures`
- `v7-make-account-user-txes`
- `v7-make-account-server-txes`
- `v7-make-account-txes`

**Rename** v6 functions (drop prefix):
- `v6-make-relationship-fixtures` -> `make-relationship-fixtures`
- `v6-make-account-user-txes` -> `make-account-user-txes`
- `v6-make-account-server-txes` -> `make-account-server-txes`
- `v6-make-account-txes` -> `make-account-txes`

**Remove vestigial `db` parameter** from the renamed functions. Full call chain:
1. `make-account-user-txes [db account-tempid n]` — `db` is unused, change to `[account-tempid n]`
2. `make-account-server-txes [db account-tempid n]` — `db` is unused, change to `[account-tempid n]`
3. `make-account-txes [db opts account-uuid]` — passes `db` to the above two, change to `[opts account-uuid]`
4. `tx-commit-seeds-doseq!` — calls `(v6-make-account-txes db ...)`, remove `db` arg. Also remove `(d/db conn)` binding at top.
5. `install-schema+fixtures!` — if it passes db, update accordingly

**Remove** commented-out lines:
- `schema/v7-schema` transact
- `v7-make-relationship-fixtures` call

#### `main.cljc`

**Remove** v7 artifacts:
- Comment block referencing `:eacl.v7.relationship/*` datom attributes (around lines 17-20)
- All comment blocks with `eacl.v7.relationship/*` seek-datoms calls (around lines 56-60)
- Commented-out `v7-lookup-users-with-accounts` function block (around lines 436-472)
- `find-relation-eid` function (v6->v7 bridge helper, unused in v6)

**Rename:**
- `v6-lookup-users-with-accounts` -> `lookup-users-with-accounts`
- Update all call sites in `UserList` and the comment block

#### `data/config.clj`

- Remove stale `:eacl/type` query from comment block (`:eacl/type` is outdated, not present in v6.2 schema)
- Keep `datomic:mem://` default
- Keep commented-out dev transactor URIs

#### `eacl.clj`
- No changes needed — `make-client` API is the same

#### `data/count.clj`
- No structural changes needed
- Uses `eacl.core/count-resources` through the client, which exists in v6.2
- **Explicitly test** cursor round-tripping (v6.2 uses v2 cursor format internally) — see Step 6

### Step 4: Add SpiceDB DSL schema (keep both approaches)

Add the SpiceDB DSL string equivalent of `eacl-schema-fixtures` to `seed.clj`. Keep both — the manual `Relation`/`Permission` approach and the DSL — so we can swap and test.

```clojure
(def eacl-schema-dsl
  "definition user {}

   definition platform {
     relation super_admin: user
   }

   definition account {
     relation owner: user
     relation platform: platform

     permission admin = owner + platform->super_admin
     permission view = owner + platform->super_admin
   }

   definition vpc {
     relation account: account
     relation shared_admin: user
     relation owner: user

     permission admin = owner + account->admin + shared_admin
   }

   definition team {
     relation account: account
   }

   definition server {
     relation account: account
     relation shared_admin: user

     permission view = account + account->admin + shared_admin
     permission edit = account
     permission admin = account->admin + shared_admin
     permission delete = account->admin + shared_admin
     permission reboot = account->admin
   }")
```

Add a second install function that uses the DSL:

```clojure
(defn install-schema+fixtures-dsl! [conn acl]
  @(d/transact conn basic-schema)
  @(d/transact conn schema/v6-schema)
  (eacl/write-schema! acl eacl-schema-dsl)         ;; <-- uses DSL instead of manual fixtures
  @(d/transact conn (into entity-fixtures (make-relationship-fixtures)))
  (seed-bulk! conn)
  nil)
```

Note: `write-schema!` requires the `acl` client, which requires `conn` and `schema/v6-schema` to be transacted first. The DSL install function takes `[conn acl]` instead of just `[conn]`.

Don't run the DSL path yet — it's there for later testing.

### Step 5: Reduce seed count for correctness testing

Change `install-schema+fixtures!` default to 50 accounts (not 500):

```clojure
(tx-commit-seeds-doseq! conn {:num-accounts            50   ;; was 500
                               :min-users-per-account   10
                               :max-users-per-account   15
                               :min-servers-per-account 500
                               :max-servers-per-account 1000})
```

~50 accounts x ~750 servers = ~37k servers. Fast enough in-memory for correctness checks. Scale up later for performance.

### Step 6: Test correctness with in-memory Datomic

Start nREPL, seed, and verify.

**Seeding:**
```clojure
(require '[electric-starter-app.data.config :as config :refer [conn]])
(require '[electric-starter-app.data.seed :as seed])
(seed/install-schema+fixtures! conn)
```

**Schema check:**
```clojure
(require '[eacl.core :as eacl])
(require '[electric-starter-app.eacl :refer [acl ->user ->account ->server]])
(eacl/read-schema acl)
```

**Permission checks (can?):**
```clojure
(eacl/can? acl (->user "user-1") :view (->server "server-1"))       ;=> true
(eacl/can? acl (->user "user-2") :view (->server "server-1"))       ;=> false
(eacl/can? acl (->user "super-user") :view (->server "server-1"))   ;=> true
(eacl/can? acl (->user "super-user") :view (->server "server-2"))   ;=> true
```

**Forward lookups (lookup-resources):**
```clojure
(eacl/lookup-resources acl {:subject (->user "user-1") :permission :view
                             :resource/type :account :limit 50})
(eacl/lookup-resources acl {:subject (->user "user-1") :permission :view
                             :resource/type :server :limit 50})
```

**Counting:**
```clojure
(eacl/count-resources acl {:subject (->user "user-1") :permission :view
                            :resource/type :server})
```

**Cursor pagination (critical — verify cursor round-trips through v6.2):**
```clojure
(let [page1 (eacl/lookup-resources acl {:subject (->user "user-1") :permission :view
                                         :resource/type :server :limit 10})
      page2 (eacl/lookup-resources acl {:subject (->user "user-1") :permission :view
                                         :resource/type :server :limit 10
                                         :cursor (:cursor page1)})]
  (assert (= 10 (count (:data page1))) "page1 should have 10 results")
  (assert (= 10 (count (:data page2))) "page2 should have 10 results")
  (assert (not= (:data page1) (:data page2)) "pages should not overlap")
  {:page1 (count (:data page1)) :page2 (count (:data page2))})
```

**Cursor pagination for count-resources (verify count.clj works):**
```clojure
(require '[datomic.api :as d])
(let [db (d/db conn)
      user-ent (d/entity db [:eacl/id "user-1"])
      page1 (eacl/count-resources acl {:subject (->user (:db/id user-ent)) :permission :view
                                        :resource/type :server :limit 100})
      page2 (eacl/count-resources acl {:subject (->user (:db/id user-ent)) :permission :view
                                        :resource/type :server :limit 100
                                        :cursor (:cursor page1)})]
  (assert (pos? (:count page1)) "page1 count should be positive")
  {:page1-count (:count page1) :page2-count (:count page2)
   :cursor-present? (some? (:cursor page1))})
```

**Reverse lookups (lookup-subjects):**
```clojure
(eacl/lookup-subjects acl {:resource (->server "server-1") :permission :view
                            :subject/type :user})
```

**Cross-check with direct Datomic query (validates EACL correctness):**
```clojure
(require '[electric-starter-app.data.seed :as seed])
(let [eacl-users (->> (eacl/lookup-subjects acl {:resource (->server "server-1")
                                                   :permission :view :subject/type :user})
                   :data (map :id) set)
      direct-users (set (seed/server->user-ids (d/db conn) "server-1"))]
  (assert (= eacl-users direct-users) "EACL and direct query should agree"))
```

### Step 7: Verify Electric UI (optional)

```clojure
(dev/-main)
```
Navigate to `http://localhost:8088`. Verify 5-pane UI renders with seeded data.

---

## Notes

- **`:eacl/type` is outdated** — not a v7 attribute, just unused. Types are encoded in relationship entities (`:eacl.relationship/subject-type`, `:eacl.relationship/resource-type`). Remove all references.

- **Platform entity reference**: Working tree uses `(->platform :test/platform)` (db/ident). This is correct — entity fixtures define `:db/ident :test/platform`.

- **Datomic peer version**: deps.edn has `com.datomic/peer 1.0.6733`, transactor is `1.0.7394`. Compatible; irrelevant for in-memory mode.
