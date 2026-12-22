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

Use [native builds](../../README.md#mobile) containing the sensor module. Inspect the built permissions. Test real motion on physical iOS and Android phones with the developer menu disabled.

1. Open a support link during discovery. Verify it cannot bypass discovery. On the reporting card, check the gesture and Profile alternative. Confirm a report and return to the same card.
2. Compare deliberate shaking with scrolling, walking and setting down the phone. Try with the keyboard open, iOS shake-to-undo enabled and an Android dialog in focus. Cancel and repeat. Expect one prompt, no automatic capture or send, and no interruption of a pending confirmation, announcement, announcement preview, support form or receipt. Backgrounding, loss of focus or access must not replay motion.
3. Cover a dirty editor, a pending Search choice, a settings preview and a PDF during loading, failure and reading. Check that opening support causes no save. Open a support choice. Cancel discarding the support draft, then discard it. Also return after sending. Check the original input, selection, scroll position and file. Change owner or revoke access and verify protected work cannot reappear.
4. Let a pending settings or announcement save succeed under support. Keep support open. On return, verify that the accepted work needs no second save.
5. Inspect [outgoing metadata](contracts/README.md#mobile-entry-and-origin) after a failed match read, link or PDF opening, and after following from Home, Team or Pool. Compare Search, a stream-link form and a subsequent general request. Keep excluded data out of diagnostics. On Match, verify that “Signaler ce lien” still opens moderation for the eligible viewed version.

Record builds, devices and conflicts under [F13](../003-shared-quality/quickstart.md#native-ui-and-approved-design). Simulated callbacks qualify navigation only.

## Private-provider qualification matrix

Use an authorized isolated destination with fictional submissions for provider qualification. Verify private access to the completed request and attachments in the actual provider. Keep the provider setup and evidence in the private operating guide.
