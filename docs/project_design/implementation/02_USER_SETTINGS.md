# 02 · User Settings

## Objective and scope

Let the user edit their display name, see their account and credits, choose a TTS provider, and control Butler speech and device playback gain. Settings provides navigation into [Personal Context](03_PERSONAL_CONTEXT.md) and the logout action from [Authentication](01_AUTHENTICATION.md). Purchasing credits, changing email, and configuring the administrator's sequence are outside this feature.

## V1 behavior assessment

- Retain editable Name, read-only Email and Credits, provider choices, and explicit account Save. V1 combines Notes & Preferences and embeds Sound & Voice. V2 proposes filtered Context entries and a dedicated Sound & Voice destination. [V1 UserSettingsScreen and TtsChoice](../../../client/app/src/main/java/com/hellobutler/app/ui/settings/UserSettingsScreen.kt) · [V1 UserSettingsService.get/update](../../../backend/app/application/user_settings.py)
- Keep the device-local 0–100% gain and one sample per slider adjustment in `SoundVoiceSection`, plus the three automatic speech controls. They're separate from system volume and manual replay. [V1 SoundVoiceSection.kt](../../../client/app/src/main/java/com/hellobutler/app/ui/settings/SoundVoiceSection.kt) · [V1 SoundVoiceSettings.kt](../../../client/app/src/main/java/com/hellobutler/app/execution/audio/SoundVoiceSettings.kt)
- `SpeechService._choose` uses account credit and chosen method when preparing speech. Retain the choice and insufficient-credit fallback, and preserve authoritative backend accounting. V1 checks and reserves a paid charge in `_choose`, uses Open Source if the balance is insufficient, and has a `_refund` path for failed paid generation. V2 retains the behavior and defines its own audio identity and validation. [V1 speech.py](../../../backend/app/application/speech.py) · [V1 TTS reference](../../project_source_of_truth/backend/TTS.md)

## Detailed UI design

Use the [shared UI conventions](UI_DESIGN.md). The wireframes show the proposed screen treatment.

| Position | Contents |
|---|---|
| App bar | Back on leading edge, **User Settings** title |
| First scroll section | Account → Name field, Email read-only, Credits balance with pending/unavailable state |
| Next | TTS method → two single-select rows **Open Source** and **OpenAI**. Put fallback text directly under OpenAI when applicable. **Save account settings** beneath this section |
| Next | **Sound & Voice** navigation row → own screen with back, percentage and full-width slider at top, then **Speak reminders aloud**, **Speak Butler responses aloud**, **Speak daily briefings aloud** |
| Last | **Notes**, **Preferences**, **Personal Context** entry rows and **Sign out** |

On narrow layouts use one scroll column. Keep account errors adjacent to the form, show a slim refresh indicator above loaded content, and preserve existing values during refresh. Each switch has a label, current state and screen-reader semantics. Device switches and slider apply immediately. Retained V1 starting values for review are 70% gain, reminders off, responses off and briefings on. The slider announces percentage and supports keyboard/accessibility increments. Name uses a single-line keyboard; Next/Done dismisses keyboard without an implicit save. Returning with unsaved account edits offers Keep editing or Discard.

### Account and Sound & Voice wireframes

~~~text
+--------------------------------+    +--------------------------------+
| [Back] User Settings           |    | [Back] Sound & Voice           |
+--------------------------------+    +--------------------------------+
| Account                 scroll |    | Butler volume             70%  |
| Name   [ Ex                  ] |    | [-------------o-------]        |
| Email    ex@example.com        |    | Preview plays while adjusting. |
| Credits  24                    |    |                                |
|                                |    | Speak reminders aloud     Off  |
| TTS method                     |    | Speak Butler responses    Off  |
| (o) Open Source  ( ) OpenAI    |    | Speak daily briefings      On  |
|        [ Save settings ]       |    |                                |
|                                |    | Text and manual Listen remain  |
| Sound & Voice              [>] |
| Personal Context           [>] |    | available.                     |
| Notes                      [>] |    +--------------------------------+
| Preferences                [>] |
| [ Sign out ]                   |
+--------------------------------+
~~~

The app bar stays fixed. The settings list scrolls and keeps Save next to the account fields. Show the selected provider and effective fallback as separate text. The sound screen illustrates V1 values for review. Only expose controls once their underlying capabilities work. During preview, the percentage and thumb update live, and stopping the adjustment stops the sample.

## Detailed user interaction

| Initial state and action | Feedback and processing | Result and recovery |
|---|---|---|
| Enter Settings | Render cached account if present, fetch current settings and balance | Show Retry for failed fetch. Use “Unavailable” with no cache and identify stale displayed balance when appropriate |
| Change Name or provider, tap Save | Show dirty state, enable Save only for a valid changed draft. Show saving and suppress duplicate requests | Display accepted account values. On offline or rejection retain the draft and offer retry. Keep context and sound controls usable |
| Select OpenAI with insufficient credits | Keep the selected preference and show that OpenAI uses additional credits and falls back to Open Source when the balance is insufficient | Actual generation uses fallback; future requests may use OpenAI when affordable. Never present fallback as a saved provider change |
| Drag or adjust volume | Move slider and update gain immediately. Start one local sample on the first eligible adjustment | Further moves adjust the same sample. Stop on release, navigation or interruption. If main playback owns audio or preview is unavailable, retain gain without starting a conflicting sample |
| Toggle an automatic speech option | Update checked state, apply locally and persist | Revalidate future automatic delivery and cancel affected pending auto-starts. Text, allowed notifications and manual listening still work. Context links open the same lists as the main app |

## Business rules

Backend owns profile, credit balance and preferred TTS method. Email and credits cannot be edited. Trim a name while preserving its meaning; a missing optional display name uses neutral address. Use the V1 120-character name limit as the retained validation baseline. Limit validation to the published account contract. Profile saves update the submitted fields only and never submit a displayed credit balance. Credit checks and charging belong to generation, not UI. Charge a successfully accepted paid speech generation at most once for its generation identity, with no net charge for failed paid generation; keep V1 reasoning charges separate from speech accounting. Repeated playback uses ready compatible audio without a new charge. Device gain and automatic speech flags are independent of backend provider selection.

## Execution flows

Fetch accepted account settings → present cache and server state → validate changed fields against current account → save → publish accepted state. A TTS method change invalidates incompatible prepared speech for future execution under [Event Execution](08_EVENT_EXECUTION.md), without rewriting briefing content. At generation, check current affordability once at the protected accounting boundary, generate with the effective provider, and publish only audio matching content and policy. Slider and switch updates go straight to durable device settings and shared playback.

## Information and state requirements

Account ID, optional name, immutable email, available credits, chosen provider, profile revision or equivalent update guard. Speech generation also knows effective provider, content revision and charge outcome. Device stores gain plus three flags. Identify cached, refreshing, ready, dirty, saving and failed account states; leave effective provider unknown until selected by backend for that generation.

## Edge cases and recovery

Reconnect after a failed save and retry against the current revision. An older settings fetch must not erase a dirty draft. A balance change during generation must never overdraw credit or double-charge a retry. Volume zero stays zero; platform route, volume, system policy and focus still apply. On account change, private settings content disappears immediately.

## Acceptance scenarios

- **Given** Name “Nguyen” and a displayed credit balance, **When** the user saves “Ex”, **Then** the app reflects the accepted name and cannot submit any credit change.
- **Given** OpenAI selected and no funds, **When** speech is prepared, **Then** open-source audio is used when available and the chosen method remains OpenAI.
- **Given** reminder speech is off, **When** a reminder is due, **Then** eligible textual delivery still occurs and manual listening remains possible.
- **Given** the volume thumb moves from 40% to 80%, **When** the gesture ends, **Then** one preview tracks gain, stops, and 80% is restored on reopening.

## Implementation boundaries and verification

Use one TTS selection/charging path across supported speech and one playback gain control. Test save/retry, concurrent charging, fallback, and prepared-audio invalidation. Verify slider, audio interruption, accessibility, and read-only fields on Android. Review pending defaults, charge values and automatic speech interruption behavior in the [roadmap](README.md#open-product-decisions).
