# Daily Event Management

Status: implementation specification; resolve open decisions before affected coding.

## Objective and scope
Manage daily occurrences and derived upcoming commitments.
Implement this capability in the V2 foundation; do not implement unrelated future features.

## UI design
Separate Daily Events screen with date, add, refresh and account navigation; chronological cards with start/end when known, title, concise description, icon/status and configure action; reminders identifiable by tag, upcoming section below today with Ongoing label. Open event detail/editor only here: title, description, date/time pickers, optional duration/end, achievable flag, reminder lead, completion selection when applicable, Save/Delete/Cancel. Upcoming editor supports occurrence vs series scope when applicable.

## User interaction and business rules
Add/edit/delete updates timeline projection by real event ID; reschedule reorders, preserves completion and invalidates old triggers; delete removes block and notification, preserves cancellation marker against regeneration. Validate time/duration consistency; no invented duration. Achievable status unknown/completed/not completed; non-achievable tracks delivery only. Work morning/afternoon independently when applicable. Direct edits offline durable; no manual regenerate plan button.

## Technical constraints
Daily Event is sole source for title, schedule and achievement. Upcoming derives from context. No independent reminder or conversation event copy. Explicitly distinguish deletion/cancellation from non-completion.
Follow AGENTS.md; propose concrete implementation and verification before coding. V1 is a behavior reference, not an architecture constraint.

## Acceptance scenarios
Given event moved 06:30 to 07:30, same ID/status and reordered block; given deletion, no block or stale alert; given duration omitted, save succeeds; given morning work completed, afternoon remains independent.

## Verification
Verify applicable UI states on Android, persistence and failure paths with focused tests. Report unverified cases.
