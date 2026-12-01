# Personal Context

## Purpose

Enable Butler to understand the user and maintain relevant personal information for personalized assistance.

## 1. Personal Profile

Initial personal profile information includes:

- Name.
- Gender.
- Date of birth or birth year, depending on information provided.
- Country.
- Career.

All information is optional.

Additional personal information may be maintained when relevant to Butler's responsibilities. The initial profile does not limit what Butler can understand about the user.

## 2. Context Categories

Butler distinguishes information according to its meaning and applicability.

| Category | Example |
|---|---|
| Personal information | I work as a software engineer. |
| Preference | I love going to the beach. |
| Routine | I exercise every weekday. |
| Commitment | I have a meeting next Friday. |
| Temporary circumstance | I feel tired today. |

These categories describe business meaning, not technical data structures.

## 3. Remembering and Updating Information

Butler remembers relevant information through natural interactions without requiring explicit instructions to remember it.

Butler distinguishes permanent changes from temporary exceptions.

| User statement | Expected behavior |
|---|---|
| I usually wake up at 6 AM. | Remember the regular waking time. |
| Tomorrow, wake me up at 7 AM. | Apply a temporary exception. |
| From now on, wake me up at 7 AM. | Update the regular waking time. |
| I feel tired today. | Remember a temporary circumstance. |

Explicit corrections take precedence over previous information without affecting unrelated context.

## 4. Context Eligibility and Maintenance

Personal context may have an eligible time range that determines when it applies.

| Context | Eligibility |
|---|---|
| I love going to the beach. | Indefinite |
| I usually wake up at 6 AM. | Recurring, until changed |
| I'm going to the park tomorrow. | Tomorrow only |
| I'm taking five days off starting tomorrow. | Five consecutive days |
| I'm going to the gym at 7 PM for five days starting tomorrow. | Five consecutive days |

Whenever Butler uses personal context, including during interactions, planning, briefings and summaries, it is responsible for evaluating its relevance and eligibility.

Butler must:

- Use relevant and applicable context.
- Preserve future context before its eligible period begins and throughout that period, even when it is not applicable today.
- Update information that has been superseded.
- Remove expired, obsolete or no longer applicable context.
- Preserve lasting preferences unless corrected or demonstrably irrelevant.

Generating a Daily Event from personal context does not itself make that context obsolete.

Removing expired context must not unintentionally remove historical Daily Events.

Time-bound context that remains applicable beyond today is presented as Upcoming Events according to [Daily Planning](DAILY_PLANNING.md#7-upcoming-events).

## 5. Context Management

Both the user and Butler can manage personal context.

Users can view, add, edit and remove context through Settings or natural interactions with Butler.

Butler can independently maintain context according to its meaning, relevance and eligibility within the user's delegated authority.

Changes must be reflected in subsequent assistance.

## 6. Data Ownership and Synchronization

Personal Context is authoritative for preferences, routines, future commitments and temporary circumstances. Upcoming Events are a derived view, not separate records.

Existing manageable records have stable identifiers. Direct user edits are valid without AI processing. Support local viewing and editing while offline, with pending changes synchronized when connectivity returns.

Preserve the latest accepted change to the affected record; stale AI decisions or synchronization results must not overwrite newer user changes. Deletions must not be undone by stale data. Unrelated edits remain intact. When ordering or intent cannot be established reliably, preserve the explicit user decision and surface unresolved conflicts rather than silently losing data.

Evaluate changes against already-generated Daily Events. Apply necessary adjustments within the intended scope while preserving unrelated events, cancellations and explicit occurrence-specific overrides. Expired context cleanup must not erase historical events.

### Behavior examples

- Change tomorrow's gym commitment after tomorrow's plan exists: update the commitment and affected occurrence, unless an explicit occurrence-specific override remains applicable.
- Edit a preference offline: retain the local edit and synchronize later without reverting it to stale server data.
- Remove expired context: preserve historical Daily Events.

## Technical Design Decisions

- Memory relevance and uncertain expiration criteria: preserve uncertain information rather than deleting it without evidence; refine criteria during Technical Design.

## Interaction and settings integration

Natural interaction learns context progressively, asks only essential missing information and uses known answers. Direct management through User Settings edits the same Personal Context records without AI. See [Personal Context](../implementation/03_PERSONAL_CONTEXT.md) for management and [User Settings](../implementation/02_USER_SETTINGS.md) for account/profile and delivery preferences. Preferences use the shared context model.
