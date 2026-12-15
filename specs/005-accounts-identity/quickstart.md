# Quickstart: validate account lifecycle

Use the [local development setup](../../README.md#local-development), controlled identity inputs and fictional accounts and media. Use the repository checks for generated contracts, backend behavior and the mobile account flows.

## Contracts and profile data

Start with the [account contract](contracts/README.md). Check profile validation, current ownership, atomic saves and usable feedback after a refusal or a failed save.

## Authentication and isolation

Switch from account A to guest to account B with A's work pending. Check that each account owns its data, drafts, feedback and navigation. Exercise refusal and explicit retry through the same local tests.

### Native entry and account availability

Observe ordinary entry on a compatible native client after identity resolves. Pending or failed account reads affect their dependent destination while guest and allowed navigation remain usable.

### Provider and device qualification

Use authorized disposable accounts for native sign-in, renewal and departure. Keep native provider observations separate from controlled account and session tests.

## Native photo and shared control

Select, crop, cancel, replace and remove a synthetic photo. Verify that only explicit Save applies the candidate and that read or save failures retain admissible input.

## Profile overview and editor qualification

Check the profile and editor through their ordinary routes, including failed reads and saves, useful controls, native navigation and accessibility.

### Account and photo readiness — A34

Hold the optional photo read. The ready account still renders a usable profile and editor. Required account failure uses its own recovery path.

## Erasure and return

Follow the [erasure requirements](spec.md#functional-requirements) with fictitious accounts. Verify acknowledged deletion, explicit return and isolation from a replacement account.

### Mobile erasure

Cover refusal, an acknowledged deletion and local cleanup retry. An old callback must leave a replacement account untouched.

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
