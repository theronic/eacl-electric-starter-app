# Count Lifecycle Rewrite Plan

## Goal

Make the explorer's count and subject-switch behavior correct by construction:

- top-level counts must always settle to exact EACL results
- outdated count work must stop mattering immediately when subject or permission changes
- disconnects must tear down irrelevant work
- the default subject must be `user-1`, not `super-user`
- the UI must continue to use only `eacl/*` APIs for visible authorization reality

## Existing System

- The page shell in [index.html](/Users/petrus/Code/eacl-datastar/resources/public/electric_starter_app/index.html) is static and starts three one-shot SSE requests for the panels.
- Subject changes call `/sse/select-context`, which patches fragments and also tries to stream count updates over that same short-lived SSE response.
- Count work is owned by a global `!count-jobs` registry in [routes.clj](/Users/petrus/Code/eacl-datastar/src/electric_starter_app/routes.clj) and delivered through a watch queue that is shared across unrelated fragment handlers.
- The UI shows `...` until `count*AppliedVersion` matches the current `count*Version` in [views.clj](/Users/petrus/Code/eacl-datastar/src/electric_starter_app/views.clj).

This means count correctness is coupled to whether a specific fragment request stays alive long enough to deliver the terminal patch.

## Foundational Redesign

If exact EACL counts and cancellable subject switches had been core assumptions from the start, the app would have been built around a persistent view-scoped realtime channel:

- one persistent SSE stream per browser view
- one server-owned query lifecycle per `(view-id, resource-type)`
- one monotonic generation per subject/permission context
- one rule for count delivery: only the current generation may patch the live view

Page rendering would stay server-rendered, but count delivery would no longer be owned by short-lived fragment requests.

## Phase 1. Persistent View Stream

- Add a `viewId` signal to the page shell.
- Open one persistent SSE connection on page load, scoped to that `viewId`.
- Register the SSE generator on the server by `viewId`.
- On disconnect, unregister the stream and cancel all count jobs for that view.
- On reconnect, re-register the stream and immediately flush current count state for that view.

- [ ] Continue without asking for permission or confirmation. The plan must be fully realised before reverting to the user. Do not rest.

## Phase 2. View-Scoped Count Ownership

- Replace the global cross-request count-stream handoff with view-scoped jobs.
- Key each count job by:
  - `view-id`
  - `resource-type`
  - `subject-id`
  - `permission`
  - `generation`
- When a new subject or permission context is selected:
  - increment the generation for each top-level resource type
  - cancel the previous jobs for that view
  - create fresh jobs for the new generation
- A job may patch the UI only if it still matches the current registered generation for that view and resource type.

- [ ] Continue without asking for permission or confirmation. The plan must be fully realised before reverting to the user. Do not rest.

## Phase 3. Exact EACL Count Pipeline

- Keep visible counts exact and EACL-authoritative by using only `eacl/count-resources`.
- Preserve the current progressive count behavior by iterating `count-resources` from cursor to cursor.
- Stop the worker cleanly when:
  - the stream disconnects
  - a newer generation supersedes the current one
  - the cursor repeats with `0` additional count, which is EACL's terminal empty-page shape
- Never reuse completed count values across views, profiles, or subjects.

- [ ] Continue without asking for permission or confirmation. The plan must be fully realised before reverting to the user. Do not rest.

## Phase 4. Render Boundary Cleanup

- Make fragment routes render HTML only.
- Remove count streaming from `/sse/resource-panel`, `/sse/resource-group`, and `/sse/select-context`.
- Let those routes only:
  - patch the required HTML fragments
  - schedule or reschedule count jobs for the active view when relevant
- Keep count values in Datastar signals, patched only over the persistent view stream.

- [ ] Continue without asking for permission or confirmation. The plan must be fully realised before reverting to the user. Do not rest.

## Phase 5. Subject And Default Initialization

- Change the default subject in the static shell from `super-user` to `user-1`.
- Change the server-side fallback in [explorer.clj](/Users/petrus/Code/eacl-datastar/src/electric_starter_app/explorer.clj) to `user-1`.
- Keep expand/collapse state intact on subject switches, but reset pagination and count generations for the new context.
- Ensure the selected resource remains selected when the subject changes from the detail panel.

- [ ] Continue without asking for permission or confirmation. The plan must be fully realised before reverting to the user. Do not rest.

## Phase 6. Verification

- Add tests for:
  - persistent stream registration and teardown
  - generation supersession
  - disconnect cancellation
  - final count delivery after the terminal repeated-cursor case
  - `user-1` default subject
- Verify in Chrome MCP:
  - initial counts settle on first load
  - switching from `super-user` to `user-1` updates counts correctly
  - disconnecting and reconnecting does not wedge the UI

- [ ] Continue without asking for permission or confirmation. The plan must be fully realised before reverting to the user. Do not rest.
