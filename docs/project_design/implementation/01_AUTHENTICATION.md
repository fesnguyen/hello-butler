# 01 · Authentication

## Objective and scope

Register or sign in with email/password or Google, restore an existing session, and sign out safely. This is the entry gate for all account-scoped features. [User Settings](02_USER_SETTINGS.md) owns profile and the sign-out entry point. Password recovery, provider unlinking and V1 account migration need separate decisions.

## V1 behavior assessment

- `AuthContent` places the Google button above the email form and toggles registration on the same screen. Retain the layout, password reveal control and inline validation. [V1 AuthScreen.kt](../../../client/app/src/main/java/com/hellobutler/app/auth/AuthScreen.kt)
- `restoreSession` retains local access on a transient refresh failure. `refreshAfterUnauthorized` coalesces refresh and `logout` invalidates the session locally even on request failure. Retain the outcomes, and give the user clearer recovery feedback. [V1 AuthRepository.kt](../../../client/app/src/main/java/com/hellobutler/app/auth/AuthRepository.kt) · [SecureSessionStore.kt](../../../client/app/src/main/java/com/hellobutler/app/auth/SecureSessionStore.kt)
- `register`, `google`, `refresh` and `logout` establish the account/session capabilities to preserve. V1 requires a verified Google email, reuses a matched provider subject, and rejects an unlinked Google identity when that email already exists. Keep server-side identity verification. V2 migration and any new linking behavior require approval. [V1 auth service](../../../backend/app/application/auth/service.py)

## Detailed UI design

Use the [shared UI conventions](UI_DESIGN.md). The wireframes show the proposed screen treatment.

| Region | Sign in | Create account | Restoring / offline |
|---|---|---|---|
| Top, centered | Butler mark, “Welcome back” | Butler mark, “Create your account” | Mark and “Restoring session…” while local account is being identified |
| Main card | Continue with Google, “or use email”, Email, Password with eye icon | Same fields, with password requirement under the field | With a recognized cached account, open its timeline after the local restore check and indicate offline status there |
| Below fields | Inline validation or recoverable request error, then full-width **Sign in** | Same placement, **Create account** | With no cached account, stay on auth screen and show “Connect to sign in” |
| Footer | **Create an account** | **Back to sign in** | Retry when useful |

Scroll the form above the keyboard on short screens. Email uses the email keyboard and Next focuses Password. Password uses a masked field and Done submits when valid. The eye announces Show/Hide password. Highlight invalid fields with text and move accessibility focus to the first invalid field. During a pending request show progress on the active action, disable other submissions and let the system cancel a Google picker. On retry keep input in the current screen, with the password masked. Never persist a draft password across process death.

### Login and registration wireframes

~~~text
Sign in                               Registration
+--------------------------------+    +--------------------------------+
|          Butler mark           |    |          Butler mark           |
|          Welcome back          |    |      Create your account       |
|    [ Continue with Google ]    |    |    [ Continue with Google ]    |
|          or use email          |    |          or use email          |
| Email     [ex@example.com   ]  |    | Email     [                  ] |
| Password  [••••••••   Show ]   |    | Password  [••••••     Show ]   |
|                                |    | Use at least 8 characters.     |
|           [ Sign in ]          |    |       [ Create account ]       |
|      [ Create an account ]     |    |        [ Back to sign in ]     |
+--------------------------------+    +--------------------------------+
~~~

The form and footer scroll together above the IME. The registration example shows an inline validation error. For a rejected sign-in, show “Email or password is incorrect” directly above Sign in. A connection failure uses the same space with Retry. Continue with Google opens the Android account picker over the current form. When it returns an account, show progress at that button until verification completes. Dismissing the picker returns to the form and preserves its draft.

~~~text
Google account picker                 Sign-in failure
+--------------------------------+    +---------------------------------+
| Choose an account   [Close]    |    | Welcome back                    |
| ex@example.com                 |    | Email     [ex@example.com   ]   |
| [Use another account]          |    | Password  [••••••••   Show ]    |
+--------------------------------+    | Email or password is incorrect. |
                                      |          [ Sign in ]            |
                                      +---------------------------------+
~~~

## Detailed user interaction

| Initial state and action | Immediate feedback and processing | Result, failure and cross-feature effect |
|---|---|---|
| Signed out, tap the footer | Switch mode in the same form, keep email, clear password and previous errors | No request. Back from registration returns to sign in |
| Enter email/password, tap primary action | Validate email and required credentials, show inline error or busy state | Valid registration or login opens the account's conversation after local session installation. Duplicate email on registration offers sign-in. Invalid credentials preserve the form and allow retry |
| Tap Continue with Google | Open system account picker and submit selected proof once | Dismissal returns to idle. Unavailable or rejected provider shows actionable error and leaves the email form available |
| Launch with a cached session | Restore account ownership before displaying cached content, then refresh when possible | Network failure keeps access to that account's available offline data. Definitive rejection returns to sign in and hides all private surfaces |
| Tap Sign out in Settings and confirm | Gate private surfaces immediately and invalidate local access while handling revocation | Return to sign in even if offline. Widget, playback, notifications and pending account jobs stop exposing the previous account. Cancelling confirmation leaves the session active |

## Business rules

Account ownership follows a stable backend user ID. Backend derives identity from the authenticated session and checks resource ownership. Client serializes refresh for one current session and retries an eligible unauthorized request at most once. Treat transport errors differently from an invalid or revoked session. Credentials and auth proofs must not appear in logs, drafts or UI errors. Reuse the V1 eight-character registration minimum as the retained baseline pending a changed password policy. Login validates credentials against the account rather than imposing new registration rules on existing credentials.

## Execution flows

1. Check local inputs and session state. Submit registration, login or verified Google proof.
2. Backend validates identity, enforces uniqueness, and creates authenticated session credentials for the resolved account.
3. Install credentials and account binding, then restore only that account's local data and enable synchronization.
4. On expiry, share one refresh result across concurrent requests. On definitive failure, revoke local access and route to sign-in. A late response from a previous session cannot reinstall its credentials.
5. Sign-out cancels or invalidates account work and clears private displays. Attempt server revocation when credentials and connectivity allow.

## Information and state requirements

Account ID and email, optional profile, provider identity, short-lived access credential and revocable refresh session. Client states are signed out, authenticating, restoring, signed in, and locally authorized with connectivity unavailable. Bind cached records and requests to account plus active session generation. Secure storage owns persisted credentials. A new session discards outcomes from an older generation.

## Edge cases and recovery

Network loss after credential submission enables retry without duplicate accounts. Refresh racing sign-out cannot restore access. Restart during restore leaves the gate in place until account identity is known. Another account on the same phone never sees the prior user's cached conversation, prepared audio, notifications or widget. If connection is unavailable at logout, local sign-out succeeds and must never imply confirmed backend revocation.

## Acceptance scenarios

- **Given** email `ada@example.com` and a seven-character registration password, **When** Create account is tapped, **Then** the password error appears and no register request starts.
- **Given** a signed-in user with cached events, **When** the app restarts offline, **Then** that user can read the cache and revalidate the session upon reconnection.
- **Given** two requests receive an expired-access response together, **When** refresh succeeds, **Then** both use the replacement credential and only one refresh occurs.
- **Given** user A's response is displayed on a widget, **When** A logs out offline and B signs in later, **Then** A's response disappears at logout and never appears under B.

## Implementation boundaries and verification

Backend owns provider verification, credential issuance/rotation and revocation. Client owns secure storage, session gating and account-scoped cleanup. Test rejection, refresh races and cross-account reads. On Android verify scroll/keyboard, picker dismissal, restore and offline logout with a widget. See the [roadmap](README.md#open-product-decisions) for account migration, provider linking and pending offline writes on logout.
