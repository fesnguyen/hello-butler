# Hello Butler shared UI design

**Approved behavior** comes from the [product principles](../PRODUCT_PRINCIPLES.md) and the owning feature specs. The authenticated main screen displays Daily Events, Anytime Events and Upcoming Events. Conversation is a dismissible overlay entered through the fixed Talk and Text controls. Timeline timestamps overlay selected blocks. Achievement confirmation is reversible and shares the actual event ID across surfaces.

The light visual identity, navigation and screen treatments below are approved (2026-12-02). Wireframes are spatial guides; illustrative mockup content does not authorize new fields, features or event states. The [decision register](README.md#open-product-decisions) tracks policies that still need approval.

## Navigation

```mermaid
flowchart TD
    Launch["Launch or session restore"] --> Session{"Usable account?"}
    Session -->|No| Auth["Sign in or register"]
    Session -->|Yes| Home["Main Screen"]
    Auth -->|Success| Home
    Widget["Widget Open or Talk"] --> Gate["Resolve account and target"]
    Notification["Notification body or action"] --> Gate
    Gate -->|Signed out| Auth
    Gate -->|Valid navigation target| Home
    Gate -->|Read or manage event| Events["Daily Events"]
    Gate -->|Eligible achievement action| Update["Update actual event"]
    Home -->|Profile menu| Profile["Profile"]
    Home -->|Personal Context| Context["Personal Context"]
    Home -->|Log out| Auth
    Home -->|Talk or Text| Overlay["Conversation Overlay"]
    Overlay -->|Close| Home
```

```mermaid
flowchart TD
    Events["Daily Events"] -->|Add or Configure| Detail["Event detail or editor"]
    Events -->|Upcoming item| Scope["Commitment editor"]
    Detail -->|View briefing| Review["Read-only briefing"]
    Overlay["Conversation Overlay"] -->|View briefing| Review
    Detail -->|Back| Events
    Scope -->|Back| Events
    Review -->|Back| Caller["Originating screen"]
    Home["Main Screen"] -->|Profile dropdown: Personal Context| Context["Personal Context"]
    Context -->|Add or Edit| Editor["Context editor"]
    Editor -->|Back| Context
```

- The main header contains Butler identity, weekday and date, Add Event and the anchored Profile dropdown. Talk and Text remain the only fixed application interaction buttons. Application Talk uses press-and-hold recording and release-to-submit. Conversation has a compact Butler header and Close action.
- Session restoration resolves account ownership before showing private content. An eligible offline session can enter the cached main screen and conversation. Sign out clears the private back stack and returns to authentication. A stale or foreign-account external action cannot silently resume after sign-in.
- Widget **Open** targets the current conversation. Tap **Talk** to transfer into visible recording after session and permission checks, with **Stop and Send** and **Cancel**. Both gestures use the same [Natural Interaction path](04_NATURAL_INTERACTION.md#business-rules). Leave widget long-press to the launcher. See [Home Screen Widget](11_HOME_SCREEN_WIDGET.md) for the handoff.
- Android notification body taps resolve the current event. Opening reminders and prompts target their available conversation block, with Daily Events as fallback if no block is visible. Briefing content taps open read-only review. Eligible completion actions can update the event directly. A missing, cancelled or unauthorized target opens the safe owning surface with neutral feedback. [Event Execution](08_EVENT_EXECUTION.md) owns eligibility.
- Closing Conversation returns directly to the event list without changing its scroll position. Reopening restores history. Profile and Personal Context are destinations from the main header dropdown; event editors are reached from the event list. A direct external entry builds the safe parent route with the Main Screen as authenticated root. Back dismisses the topmost keyboard, overlay or dialog before navigating, subject to active recording and draft rules.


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


Use primary container `#D6EEE1` with on-primary-container ink `#12392D`, secondary `#66583F` and container `#E9DCC6`, surface `#FFFDF7`, surface variant `#E9ECE6`, and outlines `#747B75` and `#D4D8D2`. Use white on Forest. Authentication uses a 24 dp side gutter, 28 dp card radius and 20 dp inner padding, with Google above the email form. Use rounded outlined fields and a full-width Forest primary button. Profile keeps the same field hierarchy and clear screen-level Save. Event cards place time beside title and status, and use a dedicated editor for deliberate changes.

## Approved screen treatments (2026-12-02)

Use the following visual direction as the implementation reference. Favor a clean, flat Cream background on every screen; omit decorative landscapes, botanical shadows, textures and oversized artwork. Use restrained borders, subtle elevation, Forest accents and Amber for current-event emphasis. Serif headings establish identity; readable sans-serif body text and compact controls keep the app practical.

### Authentication

Center the existing Butler identity artwork and Hello Butler wordmark above a short welcome. Use a rounded, lightly elevated form with Continue with Google above the email/password fields, a full-width Forest Sign in action and a secondary Create account action. Keep the form scrollable above the keyboard. Do not substitute a leaf logo or invent authentication methods.

### Main screen — conversation closed

Keep a compact header with Butler identity, weekday/date navigation, Add Event and a profile icon. The profile icon opens an anchored dropdown containing exactly **Profile**, **Personal Context**, and **Log out**. Do not open a generic settings hub or a separate Preferences destination. Log out belongs to this menu, not a settings page.

Show today's Daily Events as a vertical list of compact rounded cards with a narrow leading accent, aligned time column, title and description, status and trailing Configure action. Show progress using actual event counts. Use Forest for completed and upcoming accents, Amber for the currently scheduled event, and muted treatment for past events; achievement remains independent of elapsed time. Cancellation, delivery and pending synchronization use existing supported states. Do not invent a Conflict event type or classification; a real rejected or stale edit may still require synchronization conflict review.

Anytime events follow timed events. Below them, use a restrained Upcoming divider and a **vertical list of individual upcoming commitments**, with date or date range on the left, title and optional details in the center, and occurrence action on the right. Do not replace this with horizontal day tiles, a calendar strip or day-count cards.

The fixed footer contains exactly two equal-width, equal-height controls: Talk (microphone icon) and Text (keyboard icon). Place icons to the left of labels to save vertical space. Use identical idle styling, outlined rounded controls with Forest icons and Ink labels; distinguish active recording through temporary feedback. No separate Tap to talk control in the app.

### Main screen — conversation open

Preserve the main screen behind a rounded, elevated, dismissible Conversation Overlay anchored above the footer. Use a compact Butler artwork/header and Close icon, chronological compact bubbles (Butler leading, user trailing), and existing event/result blocks with real accepted outcomes. Use Forest emphasis for user messages and neutral surfaces for Butler messages, with subdued timestamp treatment according to the selected-block timestamp rule. Keep the underlying event list scroll position. Text opens the composer with a native keyboard; the composer has an inline Send action. Do not draw a custom keyboard or duplicate Talk/Text controls. Keep the footer accessible subject to IME insets. Recording state and submission ownership remain shared across the overlay and footer.

### Profile and settings-related editing

Use a compact back header, elegant Profile heading, restrained account identity card, and clearly labeled rounded fields. Show only supported account information and writable fields defined in [User Settings](02_USER_SETTINGS.md). Email is read-only. Keep Cancel and Save reachable at the bottom, with Save in Forest. Back or Cancel with unsaved changes opens a Keep editing / Discard confirmation.

Use the same visual treatment for the Personal Context management surface: compact header, rounded rows with leading icons where useful, natural-language content, Add/Edit/Delete and relevant temporal details. There is one unified collection, regardless of whether Butler learned an item or the user entered it. Do not create a second Preferences table, screen, or origin-based category. Existing semantic categories may support applicability rules but must not split facts and preferences into separate collections. Use the settings mockup's visual grouping only; do not introduce notification, appearance, voice, language, bio or other unsupported controls. Any future device settings require separate approval. Log out remains in the main profile dropdown.

## Butler identity

Preserve the original Butler artwork in `client/app/src/main/res/drawable-nodpi/butler_identity.webp`. Use it for the authentication Butler mark and reuse it on other identity surfaces when specified. The launcher uses `@mipmap/ic_launcher`, the original 18% inset foreground and background `#0D1423`. Keep this identity artwork distinct from the Cream Forest application palette. Reuse the asset rather than recreating or recoloring it; do not restore historical application logic or widget layouts.

## Shared state patterns

- Show initial Loading when there is no usable content. Refresh existing content in place. Display a distinct empty state after loading and offer the feature's next valid action.
- Keep granular pending and validation feedback next to affected rows or controls. After offline edits, show the accepted local value with **Pending sync**. Conflict review shows the current accepted value alongside the pending proposal.
- Fixed headers and actions stay outside the scroll body. The keyboard reduces available content height and keeps the focused control visible. Selection overlays do not alter row sizes. Keep announcements and large-text behavior equivalent across coordinating surfaces.

## Screen ownership

[Authentication](01_AUTHENTICATION.md) owns the signed-out gate. [User Settings](02_USER_SETTINGS.md) owns Profile and Log out. [Personal Context](03_PERSONAL_CONTEXT.md) owns the unified list and direct edits. [Natural Interaction](04_NATURAL_INTERACTION.md) owns the dismissible conversation overlay/composer. [Daily Event Management](05_DAILY_EVENT_MANAGEMENT.md) owns the main event screen and editors. [Morning Brief](09_MORNING_BRIEF.md) and [Evening Summary](10_EVENING_SUMMARY.md) own their read-only content. [Home Screen Widget](11_HOME_SCREEN_WIDGET.md) owns launcher layout.
