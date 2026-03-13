# Count Lifecycle Rewrite Plan v2

Supersedes: [2026-03-12-count-lifecycle-rewrite-plan.md](./2026-03-12-count-lifecycle-rewrite-plan.md)

Addresses critique: [2026-03-12-count-lifecycle-rewrite-plan-critique.md](../reports/2026-03-12-count-lifecycle-rewrite-plan-critique.md)

## Goal

Make top-level counts exact, cancellable, and impossible to wedge across subject switches, reloads, reconnects, and long-running EACL queries.

## Design Principles

- EACL is the only authority for visible authorization reality.
- The server owns view lifecycle and query relevance.
- The persistent view stream is the only realtime writer of count signals.
- Logical cancellation is strict; physical interruption is best-effort.
- Reconnect must replay current state rather than restart unrelated work blindly.

## Existing System And Why It Breaks

- The shell starts short-lived panel SSE requests from static HTML.
- Count work is shared through a process-global job registry instead of a view-owned service.
- Count delivery depends on a fragment request remaining open until the final patch is sent.
- Subject changes reset client versions but do not establish a server-owned generation contract.
- Disconnect tears down the request that started a job, but not necessarily the right ownership boundary for delivery.

If cancellable exact counts had been a foundational assumption, this app would have started with a server-owned view registry and a single persistent realtime writer.

## Phase 1. Establish Server-Owned View State

- Introduce a `!views` registry keyed by `view-id`.
- Each view stores:
  - current subject
  - current permission
  - current stream epoch
  - current per-resource count generation
  - current per-resource count snapshot
  - active count job handles
- Keep the browser shell server-rendered, but require every interactive request to carry `viewId`.
- Change the default initial subject to `user-1` in both the shell and server fallback helpers.

- [ ] Continue without asking for permission or confirmation. The plan must be fully realised before reverting to the user. Do not rest.

## Phase 2. Add A Persistent View Stream Protocol

- Add one persistent SSE route for the view.
- On stream open:
  - register the stream under `(view-id, stream-epoch)`
  - replay all current count snapshots for that view
- On stream close:
  - unregister that stream epoch
  - cancel all active count jobs for that view
- A count job may patch only if:
  - the `view-id` still exists
  - the job generation still matches the view's current generation for that resource
  - the stream epoch still matches the currently registered stream

- [ ] Continue without asking for permission or confirmation. The plan must be fully realised before reverting to the user. Do not rest.

## Phase 3. Move Count Orchestration Into The View Service

- Remove count streaming responsibility from fragment handlers.
- Add helpers that:
  - update the authoritative view context on subject/permission changes
  - increment per-resource count generations
  - cancel superseded jobs
  - launch replacement jobs
  - publish new count snapshots into view state
- Fragment handlers become pure HTML renderers plus intent publishers to the view service.

- [ ] Continue without asking for permission or confirmation. The plan must be fully realised before reverting to the user. Do not rest.

## Phase 4. Supervised Count Jobs

- Replace the shared watch-queue count stream with supervised per-view count jobs.
- Preferred implementation:
  - use Missionary to supervise count tasks and cancellation boundaries
  - run synchronous `eacl/count-resources` calls on worker threads
  - treat thread interruption as opportunistic only
- Required behavior regardless of implementation detail:
  - one active count job per `(view-id, resource-type)`
  - cancellation on supersession or disconnect
  - stale completion suppression by generation and stream epoch checks
  - replay of latest snapshot to a newly registered stream
- Handle EACL's terminal repeated-cursor shape as completion, not error:
  - repeated cursor with `0` added count means done

- [ ] Continue without asking for permission or confirmation. The plan must be fully realised before reverting to the user. Do not rest.

## Phase 5. Render Boundary Cleanup

- Keep `/sse/resource-panel`, `/sse/resource-group`, `/sse/resource-node`, `/sse/resource-section`, and `/sse/select-context` focused on HTML patches.
- Do not hold those responses open for count streaming.
- Count text in the UI is rendered from count signals only.
- The persistent view stream becomes the only channel for count signal patches.
- The shell must establish the persistent stream independently of panel rendering so the UI can come up while counts are still in flight.

- [ ] Continue without asking for permission or confirmation. The plan must be fully realised before reverting to the user. Do not rest.

## Phase 6. Initialization And Subject Semantics

- Make `user-1` the initial subject in:
  - shell signals
  - server fallback defaults
- On subject or permission changes:
  - preserve expand/collapse state
  - reset pagination state
  - clear and restart count generations
  - keep selected resource unless the user explicitly selects a different resource
- Ensure initial load can succeed even if panel requests race ahead of stream registration:
  - jobs may start before the stream exists
  - stream registration must replay the latest snapshots without requiring a rerender

- [ ] Continue without asking for permission or confirmation. The plan must be fully realised before reverting to the user. Do not rest.

## Phase 7. Verification Gates

- Add unit tests for:
  - view registration and unregistration
  - stream epoch supersession
  - subject-switch generation supersession
  - stale count completion suppression
  - replay on stream registration
  - terminal repeated-cursor completion
  - `user-1` default subject
- Run app tests through nREPL.
- Verify in Chrome MCP:
  - initial counts settle on load
  - counts update when switching from `super-user` to `user-1`
  - counts do not remain at `...` after settling
  - disconnect/reconnect restores live counts without stale patches

- [ ] Continue without asking for permission or confirmation. The plan must be fully realised before reverting to the user. Do not rest.
