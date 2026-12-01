# 11 · Home Screen Widget

## Objective and scope

Provide a compact launcher surface for the latest Butler response and quick actions Open, Talk, Quick Note, Listen Aloud and private playback. Use the same account, conversation, context and player as the app. Depends on [Authentication](01_AUTHENTICATION.md), [Natural Interaction](04_NATURAL_INTERACTION.md), [Personal Context](03_PERSONAL_CONTEXT.md) and shared audio from [Event Execution](08_EVENT_EXECUTION.md).

## V1 behavior assessment

- Keep the approximate 4×4 launcher footprint, top Home action, bottom Open/Talk/Note actions, adaptive response viewport and scrollable long text. V1 `createViews` chooses compact versus collection display and supports differing Android launchers. [V1 ButlerWidgetProvider.kt](../../../client/app/src/main/java/com/hellobutler/app/widget/ButlerWidgetProvider.kt) · [V1 MainActivity.consumeNavigation](../../../client/app/src/main/java/com/hellobutler/app/MainActivity.kt) · [WidgetResponseLayout.kt](../../../client/app/src/main/java/com/hellobutler/app/widget/WidgetResponseLayout.kt)
- Retain the focused Note editor, keyboard resizing and playback-label changes. V1 playback supports `As a Call` as a private route for the same response. Give no guarantee of routing if Android cannot provide the requested route. [V1 WidgetNoteActivity.kt](../../../client/app/src/main/java/com/hellobutler/app/widget/WidgetNoteActivity.kt) · [V1 AudioResourcePlayer.kt](../../../client/app/src/main/java/com/hellobutler/app/execution/audio/AudioResourcePlayer.kt) · [V1 widget reference](../../project_source_of_truth/client/HOME_SCREEN_WIDGET.md)

## Detailed UI design

Use the [shared UI conventions](UI_DESIGN.md). The wireframes show the proposed screen treatment.

| Launcher band | Left | Center / full width | Right |
|---|---|---|---|
| Header | Butler mark | **Hello Butler** | Home icon with **Open Hello Butler** description |
| Reading card | | Latest accepted Butler response. Short response takes natural height. Long response scrolls within a bounded viewport, keeping playback/actions visible | |
| Playback row | **Listen Aloud** | | **Private Listen** (V1 label **As a Call**). Change active button to **Stop**; show preparing/unavailable feedback without clearing text |
| Action row | **Open** | **Talk** | **Quick Note** |
| Signed-out state | | “Sign in to use Butler” and **Open** | Hide private content and unavailable actions |

Use launcher-reported bounds, preserve reachable Open on small sizes and prioritize readable response and the action row as space permits. Narrow controls may wrap or use labeled icons. Never require hover. Distinguish initial loading from an authenticated empty state (“No Butler response yet”). A cached signed-in response remains visible offline. Large font handling and screen-reader labels must include current playback state. Multiple widgets reflect the same data while each retains its own layout bounds.

Quick Note opens a focused compact overlay: title and Close at top, multiline text in the center, inline error below, Save at bottom above the IME. The overlay follows the same draft and sync rules as [Personal Context](03_PERSONAL_CONTEXT.md).

### Launcher and Quick Note wireframes

~~~text
Small                        Normal (~4×4)                      Large / long response
+----------------------+    +------------------------------+    +---------------------------------------+
| Hello Butler  [Home] |    | Hello Butler          [Home] |    | Hello Butler                 [Home]   |
| Short response       |    | Latest Butler response       |    | Longer latest Butler response         |
| [Open][Talk][Note]   |    | Take a jacket this morning.  |    | More lines in this bounded viewport   |
+----------------------+    |                              |    | More content…                 scroll  |
                            | [Listen Aloud] [Private]     |    |                                       |
                            | [Open]   [Talk]       [Note] |    | [Stop · Playing]  [Private Listen]    |
                            +------------------------------+    | [Open]       [Talk]      [Quick Note] |
                                                                +---------------------------------------+
~~~

The larger response viewport scrolls independently of playback and quick actions. The active route shows **Preparing · Stop** or **Stop · Playing**. If there is no ready audio, show a disabled action or unavailable state without hiding text. On a launcher below the comfortable minimum, preserve Home/Open first and honor approved sizing policy.

~~~text
Empty / loading                    Signed out
+-----------------------------+    +-----------------------------+
| Hello Butler         [Home] |    | Hello Butler         [Home] |
| No Butler response yet.     |    | Sign in to use Butler.      |
| [Open] [Talk]  [Quick Note] |    |           [Open]            |
+-----------------------------+    +-----------------------------+
~~~

Loading replaces the empty copy with “Loading…” only while resolving the signed-in response. For Quick Note, use the [context editor wireframe](03_PERSONAL_CONTEXT.md#list-editor-and-quick-note-wireframes) as a launcher overlay, with Save above the keyboard. Close returns to the launcher.

## Detailed user interaction

| Action | Feedback and processing | Result and recovery |
|---|---|---|
| Add or resize widget | Read active account and measure card against actual bounds | Draw placeholders while resolving state. Resize preserves response and actions. Long content stays scrollable without expanding into the action row |
| Tap Home or Open | Resolve session immediately and deep link safely | Home opens the default app destination, which in V2 is the unified conversation. Open explicitly opens the conversation at the current latest response when available. Neither starts audio. Signed out opens sign-in |
| Tap Talk | Deep link into same conversation capture with mic permission and recording feedback | Stop/send or Cancel available in app. No upload for invalid/silent capture. Completion updates both app and widget from same result |
| Tap Quick Note, type and Save | Bring up editor, validate nonblank content and disable duplicate save | Save directly to same Personal Context, offline if allowed. Show local success/pending or keep text on failure. Exit without Save creates no record |
| Tap Listen Aloud or Private Listen | Target current authorized response, request shared playback and announce Preparing/Playing | On active selection tap Stop cancels that request. A route change stops previous playback before attempting new route. Private failure shows unavailable and never falls back to speaker without user action |
| Log out while response/voice is visible | Immediately render signed-out widget and revoke stale action access | Playback stops or invalidates. Old response, note editor and loading indicator cannot be restored by delayed refresh |

## Business rules

Only the current account's latest accepted Butler response selected by the shared conversation source is widget content. Preserve interaction and playback identity across widget instances. Quick Note is an explicit data edit without AI. A previous response must not win a race against a newer accepted one, and current playback state remains truthful even if the displayed response changes. Treat platform permission and routing as conditional capabilities.

## Execution flows

Observe account, accepted latest conversation state and shared playback state → render latest snapshot per widget bounds → resolve action against current account and target → delegate to capture, context or playback owner → observe shared result and rerender. Logout invalidates visibility and pending actions before older renders can publish.

## Information and state requirements

Current account/session and authorized latest response ID, text, content readiness, active playback identity/route, per-widget bounds and visual state. Account widgets share these user records with the app. No extra history, note store or independent audio state. Keep status distinctions loading, empty, ready, unavailable and signed out.

## Edge cases and recovery

Offline resize keeps authorized cached content. Delayed response or playback snapshot must not overwrite current card. Stale playback intents are checked at activation. Mic permission denial leaves Text available in app. If a different response is already playing, the app and widget share stop/switch behavior without two concurrent streams. A process restart restores cached content according to auth and never restarts ambiguous audio.

## Acceptance scenarios

- **Given** a long response in a 4×4 widget, **When** resized smaller, **Then** the response scrolls and actions remain reachable.
- **Given** signed in offline, **When** a note is saved from the widget, **Then** the same record appears in Settings and syncs once later.
- **Given** private route is unavailable, **When** Private Listen is tapped, **Then** the widget reports unavailable without audible speaker fallback.
- **Given** a new accepted Butler response and a delayed resize render of the old response, **When** both finish, **Then** the newer response remains visible.
- **Given** user A logs out with widgets visible, **When** no backend connection exists, **Then** all widgets remove A's text and route an Open action to auth.

## Implementation boundaries and verification

Launcher implementation should reuse shared state and use safe Android navigation and pending actions. Test stale renderer, logout, ownership and playback transitions. Manually verify two widgets, launcher resize, long-text scrolling, Talk, quick-note IME, route and no private leakage with device lock/logout. Exact minimum dimensions, labeling and eligibility of proactive/briefing responses on the launcher remain [open](README.md#open-product-decisions).
