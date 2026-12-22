# Quickstart: Verify support requests

Follow the [local setup](../../README.md#local-development) and [repository checks](../../README.md#verification). Use fictional contact information, descriptions and images. The [specification](spec.md) defines accepted input and the [contract](contracts/README.md) defines multipart submission.

## Essential scenarios

- Submit a fictional request as a guest and as a signed-in user. Exercise invalid input and global access refusal.
- Attach several images, then replace or remove one. Check that the form keeps its other fields after an attachment refusal.
- Simulate an incomplete submission and a lost response. Verify that the draft stays editable and a new send requires explicit action.

## Owner-integrated form and admission (US1)

Check that the draft survives an ordinary account read or recoverable failure. On an account replacement, confirm that the old draft and its pending response cannot affect the new visit.

## Native attachments and current-visit lifetime

On a compatible native client, use the actual picker and submit fictional files to a local server with provider effects controlled. Include a picker cancellation and leaving the form while a send is pending.

## Complete-receipt backend

Use the existing support tests to exercise validation, multipart binding and complete receipt. An attachment failure or unconfirmed completion must leave the result unavailable for a success confirmation.

## Explicit mobile submission

Delay the local response, verify that the form prevents a second send, and exercise the close confirmation. After failure, edit the retained draft and retry explicitly.

## Private-provider qualification matrix

Use an authorized isolated destination with fictional submissions for provider qualification. Verify private access to the completed request and attachments in the actual provider. Keep the provider setup and evidence in the private operating guide.

## Screen reporting on phones

Use the [mobile setup](../../README.md#mobile) and synthetic data. Run `npx nx run mobile:test` for recorded input sequences, interrupted subscriptions, unavailable motion, stale confirmations, access changes, URL injection and the outgoing metadata. Inspect the built permissions. Rebuild both clients after adding the sensor package. Use physical iOS and Android phones with the developer menu disabled for actual gesture checks.

1. Open help as a guest, a member, during a failed account read and after failed sign-in. In Profile, check that “Aide” contains one “Signaler un problème” row without gesture instructions. Tap it to open the form directly. Verify safe sign-in context when applicable and no previous resource. Repeat with no sensor. Block ordinary access, try a direct URL and shake as an operator without personal bypass. Neither path opens. A permitted bypass restores ordinary behavior. During onboarding, check that an initial support URL cannot skip discovery. Check that the reporting card explains the gesture and the Profile alternative. Open help by a confirmed shake on that card. Return to that same card without marking discovery complete.
2. Compare deliberate shaking with scrolling, walking and setting down the phone. Test with the keyboard up and iOS shake-to-undo enabled. Cancel and repeat. Check that one confirmation opens one form, no screenshot or send occurs, and a pending dialog, announcement, preview, form or receipt is never displaced. Backgrounding or access loss must not replay motion.
3. Exercise an unsaved editor, a filter selector, an app-owned settings preview and a PDF during loading, failure and reading. Open a support choice. Cancel discarding the support draft, then discard it. Also return after a successful controlled submission. Verify the same underlying page, input, pending selections, scroll position and valid file. Change owner or revoke access mid-flow and verify protected work cannot reappear.
4. Inspect synthetic requests for a failed match read, an external link that failed to open and a failed PDF. Check the attempted action and match ID without the URL. After following, check the visible Home, Team or Pool context. On Search check the screen alone. Compare a subsequent general request. Check the [origin contract](contracts/README.md#mobile-entry-and-origin). Check that automatic report metadata omits the selected Search tab, query, applied and pending filters, raw errors, credentials, announcement details and motion data. Keep these out of diagnostics. On Match, verify that “Signaler ce lien” still uses the eligible viewed version and its independent moderation flow.

Record actual devices, builds and unresolved conflicts under [F13](../003-shared-quality/quickstart.md#native-ui-and-approved-design). Simulated callbacks can exercise navigation and cannot qualify motion recognition.
