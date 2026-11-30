# Hello Butler V2 implementation roadmap

These specifications describe a fresh implementation in `backend_v2/` and `client_v2/`. The FastAPI health endpoint and Android connectivity screen are the current foundation. Feature behavior comes from the approved V2 design, with retained V1 behaviors called out in each specification and linked to source. The V1 [source-of-truth docs](../../project_source_of_truth/PROJECT.md) describe the running V1 system.

The [product vision](../PRODUCT_VISION.md), [principles](../PRODUCT_PRINCIPLES.md), feature documents, and workflows define intent and shared responsibilities. The implementation specs own detailed UI states, operations and acceptance. Layouts, wording and local UI mechanics described here are implementation directions. The design decisions below require product approval for the affected behavior. Existing approved decisions take precedence over conflicting V1 behavior.

## Delivery order and dependencies

| Milestone | Specification and ownership | Main dependencies |
|---|---|---|
| 1 | [01 Authentication](01_AUTHENTICATION.md) · identity, session, account isolation | V2 foundation |
| 1 | [02 User Settings](02_USER_SETTINGS.md) · profile, credits, provider and device preferences | 01. Stage speech controls with usable speech capabilities |
| 1 | [03 Natural Interaction](03_NATURAL_INTERACTION.md) · Talk/Text, shared conversation, request lifecycle | 01, 02 for speech. 04 for learning |
| 1 | [04 Personal Context](04_PERSONAL_CONTEXT.md) · facts, preferences, notes and eligibility | 01, 02 entry. Provide direct data operations before 03 applies learned changes |
| 2 | [05 Daily Event Management](05_DAILY_EVENT_MANAGEMENT.md) · authoritative event, achievement and direct editor | 01, 04. 03 renders event projections |
| 2 | [06 Task Fulfillment](06_BUTLER_TASK_FULFILLMENT.md) · natural requests and outcome validation | 03, 04, 05 |
| 3 | [07 Automatic Daily Planning](07_AUTOMATIC_DAILY_PLANNING.md) · nightly preparation and recovery | 04, 05, 06 processing and mutation rules. Agree content contract with 09 |
| 3 | [08 Event Execution](08_EVENT_EXECUTION.md) · local scheduling, notifications, phase delivery, audio | 02, 05. Add playback incrementally and share it with 03 and 11 |
| 3 | [09 Morning Brief](09_MORNING_BRIEF.md) · morning content, configuration and review | 02, 07, 08 |
| 3 | [10 Evening Summary](10_EVENING_SUMMARY.md) · fresh summary and truthful fallback | 03, 04, 05, 08. 07 runs independently |
| 3 | [11 Home Screen Widget](11_HOME_SCREEN_WIDGET.md) · launcher presentation and shortcuts | 01, 03, 04, shared player from 08 |

## How the surfaces fit together

- **Conversation** merges stored messages, current event projections and associated generated content. The conversation owns its display and capture. Daily Events owns authoritative event fields and user achievement.
- **Daily Event Execution** owns actual delivery and notification phases. It changes the wording and available actions on the same event projection and notification identity. Changes to achievement go through the same event operation whether initiated from Conversation, Daily Events or Android notifications.
- **Personal Context** owns notes, preferences and time-based commitments. Upcoming is a derived view. User Settings and the widget link to the same saved data.
- **Butler Processing** interprets the specific purpose and proposes changes. Data Management validates and accepts changes from all origins. Planning and briefings share contracts and inputs while retaining independent triggers and recovery.

For each slice, review its product and workflow links, resolve only decisions that affect the slice, propose the simplest implementation and verification plan under [AGENTS.md](../../../AGENTS.md), obtain approval for substantial work, and verify the concrete acceptance scenarios. Reuse shared behavior as soon as there is a real caller. Keep layouts and logical records independent of implementation class and persistence structure.

## Open product decisions

Every recommendation here requires approval before implementing the affected behavior. Continue unaffected work.

| Decision and owner | Alternatives and consequences | Recommended starting point |
|---|---|---|
| Event block first visibility and ordering anchor · 03/05/08 | Showing at creation surfaces edits immediately but can clutter conversation. Showing at reminder or event activity keeps the timeline compact but delays visibility. Scheduled time is predictable; reminder time follows the appearance trigger and can shift on lead changes | Show at the first eligible user-facing phase, then order by scheduled start with deterministic ties. Confirm behavior for Anytime, cancelled, events with no phases, and an event moved after visibility |
| Durationless completion · 05/08 | Ask at start, use an offset, ask only manually, or defer to a separate end-of-day policy. Automatic timing can imply an unsupported end | Keep manual achievement available, omit automatic prompt until a policy is approved |
| Classification conversion and cross-midnight entry · 05 | Retain dormant achievement through conversion or reset it with user confirmation. Cross-midnight can use an explicit end date or reject ambiguous time-only input | Preserve existing status until an explicit conversion policy; require an explicit next-day end when supported |
| Opening-to-completion alert and exact windows · 08 | Alert again for salience, replace quietly to avoid noise, or use channel preferences. Short windows are stricter but may miss delayed Android delivery | Replace quietly unless user settings explicitly allow a second alert. Define bounded windows before device scheduling |
| Initial and nightly planning timing/defaults · 07 | Initial plan on onboarding or first night. A fixed retry cadence is simple but may trail user-local constraints | Nightly default with remaining-day recovery only when useful. Choose exact local timing and lead defaults; duration remains optional, using only supported or supplied precision |
| V2 accounts and provider identity · 01 | Fresh separate accounts or an explicit V1 migration. Link verified matching email automatically or require explicit authenticated linking. Offline logout can discard pending writes or hold them isolated for later recovery | Separate accounts initially, explicit linking, and isolate pending writes until their owning account returns if retention policy permits |
| Audio/provider defaults, budgets and retention · 02/03/06 | Preserve familiar defaults and V1 provider behaviors or tune effective defaults per device/cost. Short retention limits exposure but reduces history/replay | Start with retained preference model; approve defaults, charging values, provider/voice compatibility, native fallback scope, clarification expiry, and retention before wiring paid or sensitive paths |
| Context confidence · 04 | Automatically expire clear periods, ask user about uncertainty, or retain indefinite records until evidence changes | Expire clearly bounded records after their period; keep ambiguous records unless corrected |
| Time-zone and multi-device execution ownership · 07/08 | Use account zone or device zone while travelling. Allow every device to deliver or coordinate ownership, which affects offline guarantees | Use accepted account zone for planning and a single automatic-delivery device initially. Confirm travel and transfer behavior, and the device experience while ownership is unresolved |
| Morning operations, configuration surface and rollout · 09 | Use a small bundled/approved resource catalog or arbitrary sources; stage activation or allow immediate revision rollout | Start with typed bundled/approved operations and explicit validate/activate. Confirm formats, wait limits, active-session revision behavior and safe offline fallback |
| Evening timing/manual generation · 10 | Generate at fixed offset before bedtime or through a configurable local rule. Offer explicit late generation or historical review only | Use approved bedtime-relative trigger, keep late automatic delivery disabled and start with manual review of accepted content |
| Widget policy · 11 | Include any accepted Butler text or only direct replies on the launcher. Exposing proactive or briefing content changes privacy expectations | Start with direct replies and confirm minimum launcher layout, final labels and privacy controls before expanding content eligibility |

## Review checklist

Verify source references against V1, each spec's user-visible states and concrete scenarios against approved decisions, and links and ownership across the design. Runtime testing belongs to each later feature implementation. Record which device and offline cases were actually tested.
