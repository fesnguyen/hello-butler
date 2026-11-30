# Hello Butler V2 implementation roadmap

These specifications describe a fresh implementation in `backend_v2/` and `client_v2/`. The FastAPI health endpoint and Android connectivity screen are the current foundation. Feature behavior comes from the approved V2 design, with retained V1 behaviors called out in each specification and linked to source. The V1 [source-of-truth docs](../../project_source_of_truth/PROJECT.md) describe the running V1 system.

The [product vision](../PRODUCT_VISION.md), [principles](../PRODUCT_PRINCIPLES.md), feature documents, and workflows define intent and shared responsibilities. The implementation specs own detailed UI states, operations and acceptance. The [shared UI design](UI_DESIGN.md) owns common visual and navigation conventions. Wireframes and new visual treatments are proposed implementation directions. The design decisions below require product approval for the affected behavior. Existing approved decisions take precedence over conflicting V1 behavior.

## Delivery order and dependencies

| Milestone | Specification and ownership | Staging and dependencies |
|---|---|---|
| 1 · Understands the user | [01 Authentication](01_AUTHENTICATION.md) · identity, session, account isolation | V2 foundation |
| 1 | [02 User Settings essentials](02_USER_SETTINGS.md) · account, profile, preferences entry | 01. Defer TTS choices, speech switches and calibration until they can perform real work |
| 1 | [03 Personal Context](03_PERSONAL_CONTEXT.md) · facts, preferences, notes and eligibility | 01 and Settings entry from 02. Deliver persistence, retrieval and direct changes before 04 learning |
| 1 | [04 Natural Interaction](04_NATURAL_INTERACTION.md) · Talk/Text, conversation and request lifecycle | 01 and 03. Deliver text responses, including voice transcripts. Add optional playback and relevant controls when audio is available |
| 2 · Works for the user | [05 Daily Event Management](05_DAILY_EVENT_MANAGEMENT.md) · authoritative event, achievement and direct editor | 01 and 03. Project eligible events into 04 without duplicating records |
| 2 | [06 Task Fulfillment](06_BUTLER_TASK_FULFILLMENT.md) · natural requests and outcome validation | 03, 04 and 05 |
| 3 · Provides proactive assistance | [07 Automatic Daily Planning](07_AUTOMATIC_DAILY_PLANNING.md) · nightly preparation and recovery | 03, 05 and 06 processing rules. Agree the plan/briefing content contract with 09 before either needs full delivery |
| 3 | [08 Event Execution](08_EVENT_EXECUTION.md) · local scheduling, notifications, phase delivery and audio | 02 and 05. Stage notification delivery and shared playback. Wire 02 and 04 speech affordances as capabilities become usable |
| 3 | [09 Morning Brief](09_MORNING_BRIEF.md) · morning content, configuration and review | 02, 07 and 08 |
| 3 | [10 Evening Summary](10_EVENING_SUMMARY.md) · fresh summary and truthful fallback | 03, 04, 05 and 08. 07 runs independently |
| 3 | [11 Home Screen Widget](11_HOME_SCREEN_WIDGET.md) · launcher presentation and shortcuts | 01, 03, 04 and the shared player from 08 |

The order is for the first usable slice of each spec. Final product integration can connect an early surface to a later capability. Skip the affordance until that capability can perform its action. Contracts can be agreed early without shipping unfinished UI.

## How the surfaces fit together

- **Conversation** merges stored messages, current event projections and associated generated content. The conversation owns its display and capture. Daily Events owns authoritative event fields and user achievement.
- **Daily Event Execution** owns actual delivery and notification phases. It changes the wording and available actions on the same event projection and notification identity. Changes to achievement go through the same event operation whether initiated from Conversation, Daily Events or Android notifications.
- **Personal Context** owns notes, preferences and time-based commitments. Upcoming is a derived view. User Settings and the widget link to the same saved data.
- **Butler Processing** interprets the specific purpose and proposes changes. Data Management validates and accepts changes from all origins. Planning and briefings share contracts and inputs while retaining independent triggers and recovery.

For each slice, review its product and workflow links, resolve only decisions that affect the slice, propose the simplest implementation and verification plan under [AGENTS.md](../../../AGENTS.md), obtain approval for substantial work, and verify the concrete acceptance scenarios. Reuse shared behavior as soon as there is a real caller. Keep layouts and logical records independent of implementation class and persistence structure.

## Open product decisions

Every recommendation below is a proposal. Approval is required at the named gate. Earlier work proceeds when it does not depend on that decision.

| Decision · affected specs | Established requirement | Alternatives and consequences | Recommendation for review | Approval gate |
|---|---|---|---|---|
| First event-block visibility · 04, 05, 08 | One live event projection updates as the event changes | Show at creation for discoverability or at first eligible phase for a quieter timeline. The phase approach needs rules for events without delivery | Show at first eligible user-facing phase and define how Anytime, cancelled, moved and phase-less events are represented | Before rendering event blocks in conversation |
| Event ordering anchor · 04, 05, 08 | Timeline is chronological. Keep the same event ID when rescheduled | Creation time preserves message adjacency but ignores many moves. Reminder time depends on lead. Scheduled start follows the planned day | Use scheduled start and a deterministic tie-breaker. Approve handling of undated or untimed projections and changing anchors | Before merging events with timestamped messages |
| Durationless completion · 05, 08 | Optional duration and no invented end | Prompt at start, use an offset or only allow manual correction. An automatic prompt can imply an unsupported end | Keep manual confirmation and omit automatic prompts until a policy is approved | Before scheduling durationless prompts |
| Classification conversion · 05, 08 | Achievement belongs to achievable events. Ordinary edits preserve it | Preserve dormant achievement on conversion or clear it explicitly. The two choices affect later reconversion and historical views | Preserve existing achievement until a separate conversion policy is approved | Before enabling conversion on existing events |
| Cross-midnight entry · 05 | Optional end is validated against start | Require an explicit next-day end or reject ambiguous time-only input | Require an explicit next-day end if cross-midnight editing is supported | Before accepting cross-midnight timing |
| Notification phase sound and eligibility · 08 | One notification identity across opening and completion, with no expired replay | Sound again to prompt a response, update silently, or defer to channel preference. Tight windows may miss delayed delivery | Quiet update by default and a bounded eligibility window | Before automatic phase scheduling and alerts |
| Initial and nightly planning timing · 07 | Nightly planning is automatic and recovers remaining useful activities | First plan on onboarding or at first night. Fixed retry cadence is simple but can trail changing constraints | Start nightly with useful remaining-day recovery. Approve exact timing, retry windows and reminder defaults | Before enabling production scheduling |
| Account migration, linking and offline logout · 01 | Account isolation and email/Google auth. V1 accounts are not assumed to migrate | Fresh accounts or explicit migration. Reject unlinked matches as V1 does or add an authenticated linking action. Discard pending writes at logout or retain privately for recovery | Separate accounts initially, explicit account linking if offered, and isolated pending writes only if the retention policy permits | Before any migration/linking surface or offline-write retention |
| Audio defaults and provider/accounting policy · 02, 04, 08 | User choice, affordable fallback and separate speech controls | Preserve V1 values initially or tune them by device/cost. Audio budgets and native fallback change availability and spending | Start from V1 70% gain, reminders off, responses off, briefings on. Confirm defaults, charge values, effective provider compatibility and native fallback scope | Before enabling those speech controls and paid generation |
| Clarification and sensitive history retention · 04, 06 | Store actual responses and faithful input, preserve intentional follow-ups | Keep a short fixed window or expire by context. Longer retention preserves context but increases exposure | Approve a bounded window and retention rules before storing sensitive content or retaining pending clarifications across sessions | Before enabling the affected persisted history behavior |
| Context confidence · 03 | Preserve uncertain context and explicit user scope | Expire clear periods, ask about uncertainty, or retain until evidence changes | Expire clear periods on their boundary and hold ambiguous context unless corrected | Before automatic uncertainty-dependent cleanup |
| Time zone and multi-device ownership · 07, 08 | Account-local planning and no duplicate automatic delivery | Use account or device zone while travelling. Deliver everywhere or elect a device, affecting offline guarantees | Use accepted account zone and a single automatic delivery device initially. Approve transfer and unresolved ownership behavior | Before scheduling across multiple devices or zones |
| Morning sequence and rollout · 09 | Typed, administrator-configurable and offline-prepared execution | Approved local catalog or additional resource sources. Immediate activation or staged revision rollout | Start with approved resources and Validate/Activate. Review formats, wait bounds, active session and offline rollout | Before enabling new configuration and playback operations |
| Evening timing and manual generation · 10 | Fresh eligible online generation, timely generic offline fallback and independent nightly planning | Fixed bedtime offset or configurable rule. Explicit late generation or history review only | Use an approved bedtime-relative trigger, no late automatic delivery, and manual review of available accepted text first | Before automatic trigger and any manual generation |
| Widget privacy and minimum layout · 11 | One account-scoped response view and shared player, with no prior user's content after logout | Accept any Butler message or only explicit replies. More proactive content on the launcher changes exposure | Start with direct replies. Approve content eligibility, minimum sizes, labels and privacy behavior | Before rendering private content on the launcher |

## Review checklist

Verify source references against V1, each spec's user-visible states and concrete scenarios against approved decisions, and links and ownership across the design. Runtime testing belongs to each later feature implementation. Record which device and offline cases were actually tested.
