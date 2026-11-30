# Personal Context

Status: implementation specification; resolve open decisions before affected coding.

## Objective and scope
Remember and directly manage relevant user information.
Implement this capability in the V2 foundation; do not implement unrelated future features.

## UI design
Settings opens compact list of first-person records with add, edit and delete controls; empty state; editor with content and applicable temporal/recurrence details; Save/Cancel, delete confirmation. Quick notes entry may reuse same editor; distinguish notes/preferences visually where useful without separate storage.

## User interaction and business rules
Direct edits require no AI; show pending offline changes and errors; retain future/temporary context until no longer applicable; update explicit corrections rather than duplicate; preserve unrelated records; expose ambiguous conflicts. Butler asks only essential missing details (wake/bed, work days/hours, interests when relevant).

## Technical constraints
Stable IDs, user ownership, revisions, temporal semantics; same records used by Butler, settings and widget. No separate table per conceptual category.
Follow AGENTS.md; propose concrete implementation and verification before coding. V1 is a behavior reference, not an architecture constraint.

## Acceptance scenarios
Given regular wake at 6 and tomorrow at 8, retain both scopes; given direct edit, next interaction sees accepted change; given stale AI update, newer explicit edit survives.

## Verification
Verify applicable UI states on Android, persistence and failure paths with focused tests. Report unverified cases.
