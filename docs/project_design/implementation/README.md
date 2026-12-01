# Hello Butler implementation roadmap

Rebuild Hello Butler from an empty backend and Android implementation in `backend/` and `client/`. The [vision](../PRODUCT_VISION.md), [principles](../PRODUCT_PRINCIPLES.md), feature documents and workflows specify intended behavior. The [technical design](../TECHNICAL_DESIGN.md) defines cross-feature contracts. The implementation specifications own detailed interactions, acceptance and scope. The [shared UI design](UI_DESIGN.md) owns common visual and navigation conventions.

## Delivery order and dependencies

| Milestone | Stage and ownership | Gate |
|---|---|---|
| Foundation | [00 Project Foundation](00_PROJECT_FOUNDATION.md) · clean setup, migrations, real connectivity | Verify backend, isolated database and Android build and install |
| Understands the user | [01 Authentication](01_AUTHENTICATION.md) · identity, credentials and account isolation | Foundation |
| Understands the user | [02 User Settings](02_USER_SETTINGS.md) · profile, balance and preferences entry | Authentication. Expose sound controls with functional event playback |
| Understands the user | [03 Personal Context](03_PERSONAL_CONTEXT.md) · preferences, facts and time-bound context | Authentication and Settings entry. Deliver persistence, retrieval and direct changes |
| Understands the user | [04 Natural Interaction](04_NATURAL_INTERACTION.md) · Talk and Text, text replies and timeline | Authentication, Context and shared LangGraph processing |
| Works for the user | [05 Daily Event Management](05_DAILY_EVENT_MANAGEMENT.md) · authoritative event, achievement and editor | Account and context. Project live events into the conversation |
| Works for the user | [06 Butler Task Fulfillment](06_BUTLER_TASK_FULFILLMENT.md) · scoped natural operations and actual outcomes | Context, Interaction and Event Management |
| Proactively assists the user | [07 Automatic Daily Planning](07_AUTOMATIC_DAILY_PLANNING.md) · nightly preparation and recovery | Context and event mutation rules. Define the Morning Brief content contract up front |
| Proactively assists the user | [08 Event Execution](08_EVENT_EXECUTION.md) · unified local scheduling, notifications and playback | Settings and Daily Events. Add working sound controls with supported capabilities |
| Proactively assists the user | [09 Morning Brief](09_MORNING_BRIEF.md) · accepted content and offline delivery | Planning and Event Execution |
| Proactively assists the user | [10 Evening Summary](10_EVENING_SUMMARY.md) · fresh content and truthful fallback | Conversation, context, outcomes and Event Execution. Nightly planning runs independently |
| Proactively assists the user | [11 Home Screen Widget](11_HOME_SCREEN_WIDGET.md) · launcher projection and Talk | Authentication, Conversation and event projections |

Each stage must deliver verified behavior through its real entry points before it is complete. Placeholder screens, mock business logic, fake AI responses and unconnected components do not satisfy acceptance. Defer unavailable controls until their capabilities work.

## Shared responsibilities

- Conversation projects messages, eligible events and associated content. Daily Events owns event editing and achievement. Event Execution owns actual delivery and notification phases.
- Personal Context owns preferences and temporal information. Upcoming derives from that data. Settings links into the same records.
- Butler Processing uses LangGraph to interpret purpose and propose actions. Data Management deterministically validates all accepted mutations. Planning and briefing lifecycles keep independent triggers and recovery.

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
| Initial and nightly planning timing · 07 | Nightly planning is automatic and recovers remaining useful activities | First plan on onboarding or at first night. Fixed retry cadence is simple but can trail changing constraints | Start nightly with useful remaining-day recovery. Approve exact timing, retry windows, activity duration defaults and reminder lead defaults | Before enabling production scheduling |
| Future account operations · 01 | Fresh account database and rejection of unlinked email collisions | Optional authenticated linking, password recovery or provider unlinking each needs explicit lifecycle rules | Define only if approved as a new feature | Before enabling those operations |
| Scheduled audio and accounting · 02, 08, 09, 10 | Briefing speech and offline prepared playback; server owns credits | OpenAI-generated speech is proposed for briefings. Confirm provider, model and voice, whether reminder speech uses existing approved assets, defaults for gain and automatic delivery, allowances and charges for reasoning and briefing generation | Review 70% gain, briefing speech on and reminder speech off as starting values. Specify grants, eligible charges and failure handling before enabling paid generation | Before enabling the affected controls or any metered processing |
| Clarification and sensitive history retention · 04, 06 | Store actual responses and faithful input, preserve intentional follow-ups | Keep a short fixed window or expire by context. Longer retention preserves context but increases exposure | Approve a bounded window and retention rules before storing sensitive content or retaining pending clarifications across sessions | Before enabling the affected persisted history behavior |
| Context confidence · 03 | Preserve uncertain context and explicit user scope | Expire clear periods, ask about uncertainty, or retain until evidence changes | Expire clear periods on their boundary and hold ambiguous context unless corrected | Before automatic uncertainty-dependent cleanup |
| Time zone and multi-device ownership · 07, 08 | Account-local planning and no duplicate automatic delivery | Use account or device zone while travelling. Deliver everywhere or elect a device, affecting offline guarantees | Use accepted account zone and a single automatic delivery device initially. Approve transfer and unresolved ownership behavior | Before scheduling across multiple devices or zones |
| Morning sequence and rollout · 09 | Typed, administrator-configurable and offline-prepared execution | Approved local catalog or additional resource sources. Immediate activation or staged revision rollout | Start with approved resources and Validate/Activate. Review formats, wait bounds, active session and offline rollout | Before enabling new configuration and playback operations |
| Evening timing and manual generation · 10 | Fresh eligible online generation, timely generic offline fallback and independent nightly planning | Fixed bedtime offset or configurable rule. Explicit late generation or history review only | Use an approved bedtime-relative trigger, no late automatic delivery, and manual review of available accepted text first | Before automatic trigger and any manual generation |
| Widget privacy and minimum layout · 11 | Recent authorized user, Butler and event blocks share the app’s records; logout clears all widgets | Decide lock-screen and launcher visibility, eligible private content and minimum dimensions | Define the smallest useful compact variant and verify disclosure with device lock and multiple instances | Before rendering private launcher content |
| Production Android identity · 00 and deployment | Development and candidate packages are isolated from the serving app | Confirm the release application ID, certificate and distribution channel before allowing in-place install behavior | Verify a separate install before approving final release identity and cutover | Before signing or publishing the approved production package |
| Web integration · technical design and deployment | Keep the serving Admin and Showcase operational and isolate them from rebuild data | Decide future scope, release catalog integration and location of administrator sequence controls | Keep existing operations independent during rebuild | Before connecting either application to rebuilt production data |

## Review checklist

Review each slice against its owning specifications and [AGENTS.md](../../../AGENTS.md). Check cross-feature boundaries, review unresolved decisions only at the affected stage, and record evidence from the applicable backend and device scenarios. Verify that this specification can initialize and deliver the product from empty implementation directories.
