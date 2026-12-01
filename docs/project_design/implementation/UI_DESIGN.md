# Hello Butler V2 shared UI design

**Approved behavior** comes from the [product principles](../PRODUCT_PRINCIPLES.md) and the owning feature specs. One compact conversation offers Talk and Text. The proposed navigation below uses it as the authenticated home. Daily Events is the direct editor. Timeline timestamps overlay their selected blocks. Achievement confirmation is reversible and shares the actual event ID across surfaces.

**Proposed UI direction** covers the layout, visual tokens, navigation presentation and component treatments below. Wireframes are spatial guides. The [decision register](README.md#open-product-decisions) tracks policies that still need approval.

## Navigation

```mermaid
flowchart TD
    Launch["Launch or session restore"] --> Session{"Usable account?"}
    Session -->|No| Auth["Sign in or register"]
    Session -->|Yes| Home["Conversation"]
    Auth -->|Success| Home
    Widget["Widget Home, Open, Talk, Note"] --> Gate["Resolve account and target"]
    Notification["Notification body or action"] --> Gate
    Gate -->|Signed out| Auth
    Gate -->|Valid navigation target| Home
    Gate -->|Read or manage event| Events["Daily Events"]
    Gate -->|Quick Note| Note["Quick Note"]
    Gate -->|Eligible achievement action| Update["Update actual event"]
    Home -->|Daily Events| Events
    Home -->|Quick Note| Note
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
    Settings -->|Notes, Preferences or All| Context["Personal Context with filter"]
    Context -->|Add or Edit| Editor["Context editor"]
    Editor -->|Back| Context
    Sound -->|Back| Settings
    Context -->|Back| Settings
```

- Conversation's top bar contains Quick Note, Daily Events and Settings. If space requires it, move Settings into More and omit its standalone icon there. Use one app bar per destination. Talk and Text remain in the conversation footer. The system Back gesture and leading Back button use the same behavior.
- Session restoration resolves account ownership before showing private content. An eligible offline session can enter cached conversation. Sign out clears the private back stack and returns to authentication. A stale or foreign-account external action cannot silently resume after sign-in.
- Widget **Home** opens the default conversation. **Open** targets its latest authorized response. **Talk** transfers into visible capture when the app is resumed and permission is available. **Quick Note** opens the same editor semantics over the launcher, and closing returns to the launcher. The launcher playback buttons use the shared player without navigating.
- Android notification body taps resolve the current event. Opening reminders and prompts target their available conversation block, with Daily Events as fallback if no block is visible. Briefing content taps open read-only review. Eligible completion actions can update the event directly. A missing, cancelled or unauthorized target opens the safe owning surface with neutral feedback. [Event Execution](08_EVENT_EXECUTION.md) owns eligibility.
- Daily Events and Settings return to the conversation and restore its scroll. Internal review returns to its caller. A direct external entry builds the safe parent route, with Conversation as its authenticated root. Back dismisses the topmost keyboard, overlay or dialog before navigating, subject to active recording and draft rules.

The auth gate and widget handoff adapt existing V1 patterns. V1's main screen and conversation overlay become a single conversation root and a separate Daily Events destination. The Settings-to-Context routes are filtered entries into one list. [V1 App.kt](../../../client/app/src/main/java/com/hellobutler/app/ui/App.kt) · [V1 MainActivity.kt](../../../client/app/src/main/java/com/hellobutler/app/MainActivity.kt)

## Shared visual language

| Area | Proposed treatment |
|---|---|
| Color | Take Forest `#285E4B`, Cream `#F8F6EF`, Ink `#17201D`, Amber `#C6843B`, and error `#A93D3D` from the existing light theme. Forest marks primary actions and selected accents. Amber is supporting emphasis. Errors, pending, and completion also use text or an icon so state is readable without color |
| Typography | Reserve the existing serif hierarchy for prominent page titles. Use compact sans-serif Material roles for labels, controls, and timeline body. Keep long briefing text in body typography and allow text scaling |
| Spacing and headers | Use a modest 16 dp compact-screen gutter and 8 dp spacing between related controls as starting values. Apply system insets at fixed app bars and composers. Give icon actions adequate touch targets even when their glyphs are small |
| Icons and buttons | Use recognizable Material icons with accessible labels. Filled for the primary save/send action, outlined or text for secondary actions, and explicit confirmation for destructive actions. Icon-only actions are for familiar operations with sufficient context |
| Fields, dialogs and sheets | Persist a label above or within each field, with inline validation beneath it. Keep original drafts on errors. Use compact dialogs for decisions, an IME-aware sheet/overlay for Quick Note and full scrollable editor space for longer forms |
| Cards and bubbles | Use grouping and alignment first. Keep cards low emphasis and conversation bubbles compact. Place user bubbles at the trailing edge and Butler blocks at the leading edge. Selected actions add check/semantics without enlarging the block |
| State and feedback | Show a short progress cue near the affected control. Preserve cached content while a refresh runs. Provide Retry where safe. Keep empty states brief with one relevant action. Avoid status messages that mimic new conversation turns |
| Animation | Keep feedback transient and anchored. Achievement effects are owned by [Event Execution](08_EVENT_EXECUTION.md#morning-exercise-phase-wireframes). Respect reduced motion and use a static equivalent. Nothing in restored history replays feedback |
| Light and dark | The existing app/foundation theme is light. A matching system-following dark palette is proposed. Preserve contrast and semantic roles, and review icons, overlays and focus in both modes before releasing dark support |
| Accessibility and responsiveness | Support large font, TalkBack, IME and system bars. Use logical focus order, announce changing status without stealing focus, and provide content descriptions for unlabeled icons. Allow layout to wrap and scroll before truncating required controls. On wide devices center a readable content column |

The palette and typography baseline exist in both the V1 theme and the V2 foundation. The foundation currently exposes only the connectivity screen. [V1 Theme.kt](../../../client/app/src/main/java/com/hellobutler/app/ui/theme/Theme.kt) · [V2 Theme.kt](../../../client_v2/app/src/main/java/com/hellobutler/v2/ui/theme/Theme.kt) · [V2 MainActivity.kt](../../../client_v2/app/src/main/java/com/hellobutler/v2/MainActivity.kt)

## Shared state patterns

- Show initial Loading when there is no usable content. Refresh existing content in place. Display a distinct empty state after loading and offer the feature's next valid action.
- Keep granular pending and validation feedback next to affected rows or controls. After offline edits, show the accepted local value with **Pending sync**. Conflict review shows the current accepted value alongside the pending proposal.
- Fixed headers and actions stay outside the scroll body. The keyboard reduces available content height and keeps the focused control visible. Selection overlays do not alter row sizes. Keep announcements and large-text behavior equivalent across coordinating surfaces.

## Screen ownership

[Authentication](01_AUTHENTICATION.md) owns the signed-out gate. [User Settings](02_USER_SETTINGS.md) owns account and sound controls. [Personal Context](03_PERSONAL_CONTEXT.md) owns lists, filters and Quick Note. [Natural Interaction](04_NATURAL_INTERACTION.md) owns the conversation/composer. [Daily Event Management](05_DAILY_EVENT_MANAGEMENT.md) owns event editors. [Morning Brief](09_MORNING_BRIEF.md) and [Evening Summary](10_EVENING_SUMMARY.md) own their read-only content. [Home Screen Widget](11_HOME_SCREEN_WIDGET.md) owns launcher layout.
