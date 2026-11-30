# Home Screen Widget

Status: implementation specification; resolve open decisions before affected coding.

## Objective and scope
Retain useful V1 quick access without creating another conversation.
Implement this capability in the V2 foundation; do not implement unrelated future features.

## UI design
Resizable home widget with compact latest Butler response, scrollable long response where supported, Home/Open, Talk, quick Note and Listen Aloud/private playback controls; adapt to available size, accessible labels and empty/loading states. Quick note editor has text, Save/Exit and error feedback.

## User interaction and business rules
Home opens main timeline; Talk opens same capture flow; Note saves to Personal Context without AI; playback reflects current state and stops when requested; refresh after accepted changes; signed-out widget shows safe sign-in entry, never prior user content.

## Technical constraints
Use same account-scoped data and playback path; no widget-specific conversation or event state. Respect Android widget limitations and permissions.
Follow AGENTS.md; propose concrete implementation and verification before coding. V1 is a behavior reference, not an architecture constraint.

## Acceptance scenarios
Given resize, controls remain usable; given new response, widget updates; given note saved, context list reflects it; given logout, private content disappears.

## Verification
Verify applicable UI states on Android, persistence and failure paths with focused tests. Report unverified cases.
