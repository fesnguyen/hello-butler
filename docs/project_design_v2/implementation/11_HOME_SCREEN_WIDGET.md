# 11 · Home Screen Widget

The widget is a compact launcher projection of the authenticated [conversation](04_NATURAL_INTERACTION.md). Its single conversation includes recent user messages, Butler replies and eligible event blocks. Use the main app’s block identities, text, ordering and accepted event state.

## Layout

Use a Cream surface, Forest primary action, rounded compact bubbles and clear hierarchy. Align user text to the end and Butler and event blocks to the start. In the primary 4×4 layout, give the timeline most of the vertical space and keep Talk reachable. The time in the header is illustrative. Use launcher-reported dimensions, wrap or truncate previews with a path to full content, and preserve a labeled Open action at the smallest supported size. These wireframes illustrate responsive layouts.

~~~text
Normal                               Compact
┌─────────────────────────────┐       ┌──────────────────────┐
│ Hello Butler        09:35 ↗ │       │ Hello Butler       ↗ │
│        What's next today?   │       │ Next: Team meeting   │
│ You have a meeting at 10.   │       │ 10:00 · in 25 min    │
│ Upcoming · Team meeting    │       │        [Talk]        │
│ 10:00 · Begins in 25 min    │       └──────────────────────┘
│       [Talk to Butler]      │
└─────────────────────────────┘

Empty                                 Signed out
┌─────────────────────────────┐       ┌──────────────────────┐
│ Hello Butler              ↗ │       │ Hello Butler         │
│ Start a conversation.      │       │ Sign in to continue. │
│       [Talk to Butler]      │       │       [Sign in]      │
└─────────────────────────────┘       └──────────────────────┘
~~~

| State | Behavior |
|---|---|
| Loading | Use neutral loading copy while resolving the account or first projection. |
| Empty | Invite the signed-in user to Talk or Open. |
| Ready | Show recent eligible blocks using the shared chronological order. Open targets the conversation or tapped authorized block. |
| Offline | Keep eligible cached blocks with a clear offline status. |
| Pending | Show the same processing or waiting-for-connection state as the app. If the app is holding its single unresolved offline request, Open remains available and another capture cannot submit. |
| Signed out | Replace content with a neutral sign-in action across every widget instance. |

## Talk and navigation

Use an explicit launcher action to deliver a Talk intent to the main activity whether it starts or is already open. Consume the intent once after the authenticated app reaches the resumed state. Resolve microphone permission in the foreground. A single tap on widget **Talk** starts recording in the foreground conversation once permission is available. Show visible listening feedback, **Stop and Send**, and **Cancel**. Leave long-press available to the launcher for moving, resizing or configuring the widget. Permission denial leaves a usable conversation with Text. Cancellation or leaving the active capture context discards the clip. Signed-out taps route to authentication without starting recording. Resolve stale targets to the conversation root after ownership checks.

Use the [shared Natural Interaction path](04_NATURAL_INTERACTION.md#business-rules) for validation, submission, supersession, cancellation, offline limits, persistence, LangGraph processing and the text reply. Widget tap and app hold affect only how recording starts and finishes.

Use supported App Widget views and actions. Keep the launcher projection readable with TalkBack, large text and multiple instances. Refresh from shared state when authorized messages, events, requests or account access change. Avoid continuous work for a live clock or playback and use supported launcher updates.

## Ownership and acceptance

Store only presentation dimensions and the render state needed by the launcher. Account, timeline and event data belong to the app’s shared records. Recheck current session identity before publishing each render and before handling clicks. Logout invalidates stale renders and actions before replacing all cached private previews.

- A typed user question, Butler reply and eligible reminder reach the widget without creating new records. Rescheduling updates the same event block.
- Tapping Talk with the app cold or warm resolves permissions and starts one visible capture when allowed. **Stop and Send** on valid speech produces the same accepted interaction type and conversation update as releasing held Talk in the app. Invalid or cancelled captures submit nothing. Long-press still allows the launcher to manage the widget.
- Offline cached blocks and pending status stay truthful after resize and reconnect. A renderer begun before logout cannot restore private data.
- Verify compact, normal, empty, loading, signed-out and offline states in a launcher with two widget instances, enlarged fonts and accessibility enabled.

The [decision register](README.md#open-product-decisions) tracks minimum size and launcher visibility policy for private content.
