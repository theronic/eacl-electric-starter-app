# Critique Of The Count Lifecycle Rewrite Plan

Plan under review: [2026-03-12-count-lifecycle-rewrite-plan.md](../plans/2026-03-12-count-lifecycle-rewrite-plan.md)

## Executive Judgment

The plan identifies the real ownership problem, but it is still not strict enough to guarantee the "this should never ever break" bar. It fixes the count channel in principle, yet leaves several edge conditions under-specified:

- who owns the authoritative view state
- how outdated work is prevented from patching after disconnect or reconnect
- how initial page load behaves when the persistent stream has not registered yet
- how to deal with the fact that current EACL calls are synchronous and not truly mid-call interruptible

The upgraded plan should tighten these boundaries until stale count delivery becomes structurally impossible rather than merely unlikely.

## Findings

### 1. The plan still lets the client invent too much lifecycle state

The current base plan keeps client-managed `count*Version` as the main generation signal. That is better than the current design but still backwards. If correctness is a foundational assumption, the server should own the authoritative generation and only mirror it to the client for rendering.

**Recommendation**

- Introduce a server-side view state registry keyed by `view-id`.
- Track current subject, permission, and per-resource count generation on the server.
- Treat client signals as intent and presentation, not authority.

### 2. Initial load is underspecified

The plan assumes the persistent stream exists before count jobs matter. In practice the shell currently triggers panel `data-init` requests immediately, so a count job may start before the stream connects.

**Recommendation**

- Define deterministic startup ordering:
  - shell establishes the view stream first
  - server flushes any current count snapshot on stream registration
  - panel routes may schedule work before the stream exists, but the stream must replay current snapshots on connect

### 3. The plan does not define reconnect semantics tightly enough

If a browser tab drops and reconnects, old workers may still exist briefly. Without a per-stream token, the app can accidentally patch a newly connected stream with work created for an older disconnected stream sharing the same `view-id`.

**Recommendation**

- Add a stream token or registration epoch per `view-id`.
- A job may patch only if both generation and stream epoch still match.

### 4. Cancellation language needs to distinguish logical cancellation from physical interruption

The base plan says outdated work must stop mattering, which is correct, but it does not spell out the contract clearly. Current EACL `count-resources` is synchronous; `future-cancel` cannot guarantee immediate low-level Datomic interruption.

**Recommendation**

- Make the plan explicit:
  - logical cancellation is mandatory
  - physical interruption is best-effort
  - stale work must never patch even if it completes later

### 5. Count responsibility should move out of fragment handlers entirely

The base plan says fragment routes render HTML only, but it still describes them as scheduling count jobs. That still couples query lifecycle to individual fragment requests.

**Recommendation**

- Move count job orchestration into a dedicated view-state service.
- Fragment routes should publish intent to that service, not own job lifecycle directly.

### 6. The plan is missing supervision structure

The core failure today is ad hoc concurrency. If the redesign is meant to be foundational, the async model should be explicit rather than an implementation detail.

**Recommendation**

- Adopt a supervision model for count jobs.
- Missionary is a good fit if introduced narrowly around view-scoped count tasks and cancellation.
- If Missionary is not used, the replacement must still provide the same guarantees:
  - one owner
  - cancellation on supersession
  - disconnect teardown
  - replay on reconnect

### 7. Verification must prove invariant preservation, not just happy paths

The base plan covers main flows but not the exact failure cases already observed.

**Recommendation**

- Add verification for:
  - counts never staying at `...` after a stable count completes
  - stale jobs finishing after cancellation and being suppressed
  - reconnect replaying current count state without restarting unrelated work
  - initial load completing even when stream registration happens after panel render

## Foundational Redesign Recommendations

For each proposed change, the more elegant design is:

1. Persistent stream:
   - not a helper route, but the single authoritative realtime channel for the view

2. Count ownership:
   - not request-scoped claims, but a server view service managing resource lifecycles

3. Cancellation:
   - not "try to stop the thread", but "invalidate ownership immediately and suppress stale delivery absolutely"

4. Initialization:
   - not "hope `data-init` order works", but "make replay on stream registration part of the protocol"

5. Default subject:
   - not just a UI default, but part of the initial server and client view model contract

## Required Upgrades

1. Add a server-side `!views` registry with authoritative per-view state.
2. Add a stream epoch so reconnects cannot reuse stale delivery rights.
3. Move count lifecycle orchestration into view-state helpers.
4. State explicitly that logical cancellation is strict and physical interruption is opportunistic.
5. Add replay-on-register semantics for all current count snapshots.
6. Expand tests to cover stale completion, reconnect replay, and delayed stream registration.

## Conclusion

The base plan points in the right direction, but the upgraded plan must go one step further: count correctness needs a first-class view-state model. Once the server owns view generations and stream epochs, broken count delivery stops being a race condition and becomes an invariant.
