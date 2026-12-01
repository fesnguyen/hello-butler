# Hello Butler shared UI design

**Approved behavior** comes from the [product principles](../PRODUCT_PRINCIPLES.md) and the owning feature specs. One compact conversation offers Talk and Text. The proposed navigation below uses it as the authenticated home. Daily Events is the direct editor. Timeline timestamps overlay their selected blocks. Achievement confirmation is reversible and shares the actual event ID across surfaces.

The light visual identity and shared interaction conventions are approved. Layout sketches, navigation presentation and new widget treatments guide implementation. Wireframes are spatial guides. The [decision register](README.md#open-product-decisions) tracks policies that still need approval.

## Navigation

```mermaid
flowchart TD
    Launch["Launch or session restore"] --> Session{"Usable account?"}
    Session -->|No| Auth["Sign in or register"]
    Session -->|Yes| Home["Conversation"]
    Auth -->|Success| Home
    Widget["Widget Open or Talk"] --> Gate["Resolve account and target"]
    Notification["Notification body or action"] --> Gate
    Gate -->|Signed out| Auth
    Gate -->|Valid navigation target| Home
    Gate -->|Read or manage event| Events["Daily Events"]
    Gate -->|Eligible achievement action| Update["Update actual event"]
    Home -->|Daily Events| Events
    Home -->|Settings| Settings["User Settings"]
    Settings -->|Sign out| Auth
```

```mermaid
flowchart TD
    Events["Daily Events"] -->|Add or Configure| Detail["Event detail or editor"]
    Events -->|Upcoming item| Scope["Commitment editor"]
    Detail -->|View briefing| Review["Read-only briefing"]
    Home["Conversation"] -->|View briefing| Review
    Detail -->|Back| Events
    Scope -->|Back| Events
    Review -->|Back| Caller["Originating screen"]
    Settings["User Settings"] -->|Sound and Voice| Sound["Sound and Voice"]
    Settings -->|Preferences or Personal Context| Context["Personal Context with filter"]
    Context -->|Add or Edit| Editor["Context editor"]
    Editor -->|Back| Context
    Sound -->|Back| Settings
    Context -->|Back| Settings
```

- Conversation's top bar contains Daily Events and Settings. If space requires it, move Settings into More and omit its standalone icon there. Use one app bar per destination. Talk and Text remain in the conversation footer. Press and hold Talk to record, then release to submit valid speech. The system Back gesture and leading Back button use the same behavior.
- Session restoration resolves account ownership before showing private content. An eligible offline session can enter cached conversation. Sign out clears the private back stack and returns to authentication. A stale or foreign-account external action cannot silently resume after sign-in.
- Widget **Open** targets the current conversation. Tap **Talk** to transfer into visible recording after session and permission checks, with **Stop and Send** and **Cancel**. Both gestures use the same [Natural Interaction path](04_NATURAL_INTERACTION.md#business-rules). Leave widget long-press to the launcher. See [Home Screen Widget](11_HOME_SCREEN_WIDGET.md) for the handoff.
- Android notification body taps resolve the current event. Opening reminders and prompts target their available conversation block, with Daily Events as fallback if no block is visible. Briefing content taps open read-only review. Eligible completion actions can update the event directly. A missing, cancelled or unauthorized target opens the safe owning surface with neutral feedback. [Event Execution](08_EVENT_EXECUTION.md) owns eligibility.
- Daily Events and Settings return to the conversation and restore its scroll. Internal review returns to its caller. A direct external entry builds the safe parent route, with Conversation as its authenticated root. Back dismisses the topmost keyboard, overlay or dialog before navigating, subject to active recording and draft rules.


## Shared visual language

| Area | Treatment |
|---|---|
| Color | Use Forest `#285E4B`, Cream `#F8F6EF`, Ink `#17201D`, Amber `#C6843B`, and error `#A93D3D`. Forest marks primary actions and selected accents. Amber is supporting emphasis. Errors, pending, and completion also use text or an icon so state is readable without color |
| Typography | Use medium-weight serif at 38/44 sp for display, 32/38 sp for large headings and 26/32 sp for medium headings (font size/line height). Use sans-serif at 21/27 and 16/22 sp for titles, 16/24 and 14/21 sp for body, and 14 sp semibold for action labels. Keep long briefing text in body typography and allow text scaling |
| Spacing and headers | Use a modest 16 dp compact-screen gutter and 8 dp spacing between related controls as starting values. Apply system insets at fixed app bars and composers. Give icon actions adequate touch targets even when their glyphs are small |
| Icons and buttons | Use recognizable Material icons with accessible labels. Filled for the primary save/send action, outlined or text for secondary actions, and explicit confirmation for destructive actions. Icon-only actions are for familiar operations with sufficient context |
| Fields, dialogs and sheets | Persist a label above or within each field, with inline validation beneath it. Keep original drafts on errors. Use compact dialogs for decisions, scrollable space above the keyboard for edit forms |
| Cards and bubbles | Use grouping and alignment first. Keep cards low emphasis and conversation bubbles compact. Place user bubbles at the trailing edge and Butler blocks at the leading edge. Selected actions add check/semantics without enlarging the block |
| State and feedback | Show a short progress cue near the affected control. Preserve cached content while a refresh runs. Provide Retry where safe. Keep empty states brief with one relevant action. Avoid status messages that mimic new conversation turns |
| Animation | Keep feedback transient and anchored. Achievement effects are owned by [Event Execution](08_EVENT_EXECUTION.md#morning-exercise-phase-wireframes). Respect reduced motion and use a static equivalent. Nothing in restored history replays feedback |
| Light and dark | The approved theme is light. A matching system-following dark palette is proposed. Preserve contrast and semantic roles, and review icons, overlays and focus in both modes before releasing dark support |
| Accessibility and responsiveness | Support large font, TalkBack, IME and system bars. Use logical focus order, announce changing status without stealing focus, and provide content descriptions for unlabeled icons. Allow layout to wrap and scroll before truncating required controls. On wide devices center a readable content column |


Use primary container `#D6EEE1` with ink `#12392D`, secondary `#66583F` and container `#E9DCC6`, surface `#FFFDF7`, surface variant `#E9ECE6`, and outlines `#747B75` and `#D4D8D2`. Use white on Forest. Authentication uses a 24 dp side gutter, 28 dp card radius and 20 dp inner padding, with Google above the email form. Use rounded outlined fields and a full-width Forest primary button. Settings keeps the same field hierarchy and clear screen-level Save. Event cards place time beside title and status, and use a dedicated editor for deliberate changes.

## Butler identity

Preserve the original Butler artwork in `client/app/src/main/res/drawable-nodpi/butler_identity.webp`. Use it for the authentication Butler mark and reuse it on other identity surfaces when specified. The launcher uses `@mipmap/ic_launcher`, the original 18% inset foreground and background `#0D1423`. Keep this identity artwork distinct from the Cream Forest application palette. Reuse the asset rather than recreating or recoloring it; do not restore historical application logic or widget layouts.

## Shared state patterns

- Show initial Loading when there is no usable content. Refresh existing content in place. Display a distinct empty state after loading and offer the feature's next valid action.
- Keep granular pending and validation feedback next to affected rows or controls. After offline edits, show the accepted local value with **Pending sync**. Conflict review shows the current accepted value alongside the pending proposal.
- Fixed headers and actions stay outside the scroll body. The keyboard reduces available content height and keeps the focused control visible. Selection overlays do not alter row sizes. Keep announcements and large-text behavior equivalent across coordinating surfaces.

## Screen ownership

[Authentication](01_AUTHENTICATION.md) owns the signed-out gate. [User Settings](02_USER_SETTINGS.md) owns account and sound controls. [Personal Context](03_PERSONAL_CONTEXT.md) owns lists, filters and direct edits. [Natural Interaction](04_NATURAL_INTERACTION.md) owns the conversation/composer. [Daily Event Management](05_DAILY_EVENT_MANAGEMENT.md) owns event editors. [Morning Brief](09_MORNING_BRIEF.md) and [Evening Summary](10_EVENING_SUMMARY.md) own their read-only content. [Home Screen Widget](11_HOME_SCREEN_WIDGET.md) owns launcher layout.
