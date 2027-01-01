# Quickstart: validate account lifecycle

Use the [local development setup](../../README.md#local-development), controlled identity inputs and fictional accounts and media. Run the account suite alongside the [Pro checks](../006-pro-subscriptions/quickstart.md#current-account-appearance-comparison).

```sh
npm run test --workspace=@blockout/mobile -- --runInBand src/features/accounts
```

## Contracts and profile data

Start with the [account contract](contracts/README.md). Check profile validation, current ownership, atomic saves and usable feedback after a refusal or a failed save.

## Authentication and isolation

Switch from account A to guest to account B with A's work pending. Check that each account owns its data, drafts, feedback and navigation. Exercise refusal and explicit retry through the same local tests.

### Native entry and account availability

On a compatible native client, verify that explicit guest continuation opens Search by default and a restored session retains its permitted destination. Pending or failed account reads affect their dependent destination while guest and allowed navigation remain usable.

### Provider and device qualification

Use authorized disposable accounts for native sign-in, renewal and departure. Keep native provider observations separate from controlled account and session tests.

## Native photo and shared control

Select, crop, cancel, replace and remove a synthetic photo. Verify that only explicit Save applies the candidate and that read or save failures retain admissible input.

## Profile overview and editor qualification

- Scroll to the last item, open the editor, then return without saving. The last item and version must retain their position above the measured navigation bar, with and without the offer.

Compare both audiences on iOS and Android in both themes. At 320 with enlarged text, a 32-character username and long email, check the [group order](spec.md#functional-requirements), one known status beneath the email and no gap when unknown. Compare the member portrait transition with Club and the guest card with Pro, follow and broadcast invitations. Check a single sheet surface through the bottom safe area, upper-right close, native dismissal and return to the same origin. Vary grants, required advertising choices, version and Instagram independently. Check the same group order, a separate social row and a handwritten version. Open the official profile externally. Cancel guest sign-in. On a member account exercise Back, refused discard and accepted save with one confirmation.

### Account and photo readiness — A34

Hold or fail the optional photo read. The identity and editor stay usable. Fail the initial account read, then a later refresh. Expect the common error and “Réessayer” in place of the account body, with the footer hidden and navigation, “Aide”, any required advertising choices and active announcement still accessible on the overview. Check that the first failure exposes no editing, a retained authorized account keeps its header action, and refusal removes it. Retry restores the same account’s draft without sending a change.

## Erasure and return

Follow the [erasure requirements](spec.md#functional-requirements) with fictitious accounts. Verify acknowledged deletion, explicit return and isolation from a replacement account.

### Mobile erasure

Cover refusal, acknowledged deletion and local cleanup retry. Verify that successful departure opens Search as a guest. An old callback must leave a replacement account untouched.

### Server erasure

Run the backend erasure suites with controlled provider I/O:

```sh
./mvnw -B -ntp -pl apps/backend verify \
  -Dtest=AccountErasureWebMvcTest,OriginalTargetCleanupTest,ErasureDiagnosticsTest \
  -Dit.test=EraseAccountIntegrationTest,AccountCleanupIntegrationTest,LoggingIntegrationTest
```

Check transaction rollback on local failure and bounded cleanup of the verified original target after success. For each controlled provider failure, verify one private event containing only the affected references. Check both ordinary outputs and HTTP observations for target identifiers. A queued RevenueCat deletion needs no failure event.

### Local erasure races and return

Verify that late cleanup and explicit return preserve the current account and its credentials. Re-registration starts with its own profile and authorities.

## Integration with other owners

Reuse F06–F12 tests for their owned private data, rights, notifications and moderation. Test current ownership across erasure and restoration before claiming continuity.
