# Quickstart: Verify support requests

Follow the [local setup](../../README.md#local-development) and [repository checks](../../README.md#verification). Use fictional contact information, descriptions and images. The [specification](spec.md) defines accepted input and the [contract](contracts/README.md) defines multipart submission.

## Essential scenarios

Run `npx nx run mobile:test` for context, access, motion sequences and form lifetime. Use a local server with provider effects controlled for submission checks.

1. Open **Profil → Aide → Signaler un problème** as a guest, a member and during a pending or failed account read. Expect one row with no gesture instructions. The form opens directly without a subject or a previous target, even without a sensor. Check **Besoin d’aide ?** before sign-in and after a failed attempt.
2. Block ordinary access. Try a direct link and shake as an operator without personal bypass. Neither opens support. Verify that an active personal bypass restores access. A direct link never supplies trusted origin data.
3. Try invalid inputs and correct them. Switch between the form and its choices. An ordinary account refresh preserves the draft. Replacing a known account removes both the draft and any late response.

## Explicit mobile submission

On a compatible native client, use the actual picker. Cancel a selection, attach multiple images, replace or remove one and correct a refused file without losing text. Submit fictional requests as a guest and as a member.

Tap Send twice before the form updates. Expect one request. Delay the response and try to leave. If receipt arrives while the question is open, answering it must leave the receipt visible. Simulate an incomplete upload and a lost response. Neither confirms success. Retain the open draft for correction and explicit retry. Use backend tests for multipart limits and complete receipt.

## Screen reporting on phones

Use [native builds](../../README.md#mobile) with production-equivalent permissions and development menus off on physical iOS and Android phones.

1. A direct link cannot bypass discovery. Check the gesture explanation and Profile alternative. Confirm and return to the same step.
2. Compare deliberate shaking with scrolling, walking and putting the phone down. Include the keyboard and shake-to-undo. Expect one prompt for a deliberate shake on an eligible screen. During an announcement, its preview, support, a pending confirmation, a system dialog or a provider presentation, expect none. Verify no capture, submission or replay.
3. Cover a dirty editor, Search choice, settings preview and PDF. Cancel, discard or send support. Preserve input, selection, file and position without saving. Revoke access or change account and check isolation.
4. Complete a pending settings or announcement save beneath Support. Keep Support open and avoid a second save on return.
5. Inspect [metadata](contracts/README.md#mobile-entry-and-origin) after failed Match, link and document reads, follow actions, Search, contribution and general help. Check “Signaler ce lien” still opens version-specific moderation.

Record [device evidence](../003-shared-quality/quickstart.md#native-qualification-limits) separately from simulated navigation.

## Private-provider qualification matrix

Use an authorized isolated destination with fictional submissions for provider qualification. Verify private access to the completed request and attachments in the actual provider. Keep the provider setup and evidence in the private operating guide.
