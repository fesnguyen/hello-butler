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

Time-bound context that remains applicable beyond today is presented as Upcoming Events according to `DAILY_PLANNING.md`.

## 5. Context Management

Both the user and Butler can manage personal context.

Users can view, add, edit and remove context through Settings or natural interactions with Butler.

Butler can independently maintain context according to its meaning, relevance and eligibility within the user's delegated authority.

Changes must be reflected in subsequent assistance.

## Open Decisions

- Criteria for determining whether conversational information should be remembered.
- Handling uncertain context relevance when expiration cannot be established reliably.