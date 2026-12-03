# 02 · User Settings

The main profile dropdown opens Profile or the unified [Personal Context](03_PERSONAL_CONTEXT.md) collection and provides Log out. [Authentication](01_AUTHENTICATION.md) owns session invalidation.

## Profile editor

Use the [shared visual design](UI_DESIGN.md) with a compact back header, scrollable labeled fields and explicit Cancel and Save actions.

~~~text
[Back] Profile

Display name    [ Ada                  ]
Email           [ ada@example.com      ]
Timezone        [ Asia/Bangkok         ]
About me        [ I work from home ... ]

[Cancel]                          [Save]
~~~

All four fields are editable. Display name is optional and limited to 120 characters. About me is optional, multiline and limited to 10,000 characters. Trim both fields and store blank values as absent. Butler receives About me through the existing Context Builder as profile information. Use an IANA timezone selector. Until a zone is saved, use the device timezone for Today, Upcoming and new interactions.

Save uses the accepted profile version. On conflict, reload the accepted version and retain the draft for review. Validation and network failure leave the draft intact. Back or Cancel opens **Unsaved changes** only for a changed draft, with **Keep editing** and **Discard changes** actions.

## Email verification

Changing the account email requires online reauthentication using the existing password or a verified Google proof for the account's existing provider subject. Send a single-use verification code to the new email address with a 15-minute expiry, and notify the accepted address. A one-minute resend delay limits repeat deliveries. Before accepting the profile update, validate the code, account, destination, expiry, version and uniqueness. The general profile endpoint cannot accept an unverified email change.

A successful edit preserves the account ID and established session ownership. Email/password sign-in uses the new address immediately. Google sign-in continues to resolve the same immutable provider subject, with its provider email and sign-in credentials remaining under Google ownership. Matching an email does not link providers. When email delivery is unavailable, retain the draft and report the failure.

## Acceptance scenarios

- Saving valid name, timezone and About me refreshes the accepted profile.
- A stale profile save preserves the draft for review of the current version.
- Email stays unchanged until reauthentication and new-mailbox verification succeed.
- An expired or reused code, duplicate email or mismatched provider proof cannot change account identity.
- Back, Cancel and the system back gesture use the same unsaved-change confirmation.
