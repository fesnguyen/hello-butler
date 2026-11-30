# Event Execution

Status: implementation specification; resolve open decisions before affected coding.

## Objective and scope
Deliver assistance and reversible achievement confirmation through one event block.
Implement this capability in the V2 foundation; do not implement unrelated future features.

## UI design
Compact event block in unified timeline, no sender/time label; tap reveals timestamp overlay only. Before end show title and reusable reminder text; at known end show 'Have you finished your <title>?' and two inline buttons Completed / Not completed. Keep both buttons after selection, highlight current choice; brief flying heart for completed, large thumbs-up for not completed, no extra message. Android notification uses same event identity and updates content/actions in place; dismiss obsolete opening alert. Event editing only in Daily Events.

## User interaction and business rules
Use Butler-prepared title/description; deterministic templates for lead time and confirmation, no AI per alert. Same status from notification, timeline and detail; correction allowed, no animation on restore/sync. Reschedule reorders and invalidates old triggers, deletion removes notification/block; do not infer completion or replay expired alerts. Non-achievable events have no achievement buttons.

## Technical constraints
Project event blocks from actual event IDs; one notification identity per event, schedule revisions and idempotent delivery. Keep delivery outcomes separate. Prepare resources independently of scheduling; honor permissions and speech settings.
Follow AGENTS.md; propose concrete implementation and verification before coding. V1 is a behavior reference, not an architecture constraint.

## Acceptance scenarios
Given exercise 06:30–06:45 with 5-minute lead, notify 06:25 then update at 06:45; given completion corrected, all views agree; given stale trigger, no alert; given no duration, do not invent end. Open decisions: first visibility/sort anchor and no-duration confirmation timing.

## Verification
Verify applicable UI states on Android, persistence and failure paths with focused tests. Report unverified cases.
