# Authentication

Status: implementation specification; resolve open decisions before affected coding.

## Objective and scope
Retain email/password registration and sign-in, Google sign-in and secure session restoration.
Implement this capability in the V2 foundation; do not implement unrelated future features.

## UI design
Welcome screen with Butler branding, Google button, email/password fields, password visibility toggle, sign-in/create-account switch, inline validation and loading/error feedback. Account menu offers logout.

## User interaction and business rules
Submit only valid input; disable duplicate submission; restore session on launch without flashing login; expired credentials require sign-in, transient network failure offers retry; logout clears private local data, widget and pending delivery for that account.

## Technical constraints
Enforce ownership server-side, validate Google identity, securely store refresh credentials, rotate/revoke sessions; no secrets in client. V1 account migration is not implied.
Follow AGENTS.md; propose concrete implementation and verification before coding. V1 is a behavior reference, not an architecture constraint.

## Acceptance scenarios
Given valid credentials, sign in and open conversation; given invalid credentials, remain on form with error; given another account, no previous account data is visible.

## Verification
Verify applicable UI states on Android, persistence and failure paths with focused tests. Report unverified cases.
