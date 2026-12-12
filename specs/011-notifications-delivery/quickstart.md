# Quickstart: Verify notifications

Follow the [local setup](../../README.md#local-development) and [repository checks](../../README.md#verification). Use fictional accounts, follows and match events on disposable PostgreSQL. Read the [specification](spec.md) for the notification rules and the [contracts](contracts/README.md) for the API.

## Qualification boundaries

Use controlled provider responses in local tests. On a compatible native client, check a representative inbox, Match navigation and guest fallback, including enlarged text and failed reads. Reserve real push delivery and badge qualification for authorized test devices.

## Essential scenarios

- Verify that one eligible match event produces one entry for a follower with overlapping follows. Include an ineligible event and a follower who joins after selection.
- Open an unread card, then reopen it once confirmed read. Expect two Match navigations, one PATCH and one inbox invalidation. Check navigation after a failed acknowledgement and system taps with and without a matching account.
- Change accounts with an inbox request in flight and verify that the previous account's entries never appear under the new account.

## Sporting copy

Use the existing message, inbox API and push delivery tests to check the [four fixed messages](spec.md#sporting-notification-wording) and the official special score `F/P`. Verify that missing team names or the required official score skip only the affected push, with a preparation warning identifying the family and reason. Verify that link withdrawal, a corrected start or final result preserves the previously selected push family if the other delivery requirements hold. Refresh the inbox to verify that withdrawn video wording disappears and a final result removes the live wording.

Use the four examples from the wording table on iOS and Android with compatible native clients and fictional matches. Also check `Score final : F/P.` in the push and `F/P` on the card.

Observe all four families in the Notifications tab and the collapsed and expanded system views. Repeat with two long team names and enlarged text. Check that the collapsed title identifies the event, the expanded view identifies the match and its status, and the card shows only the additional facts. Record the platform, client build, accessibility setting and observed results. Distinguish a controlled system presentation from actual physical receipt through the push provider.

## Inbox traversal qualification

On PostgreSQL, keep one mark uncommitted. A second account must be able to commit its own mark for the same match or another in that pool. Check that repeated PATCH requests return 200 while authorized and that a waiting mark respects concurrent loss of visibility, purge and erasure.

Page through entries with equal timestamps and retry a failed continuation. Verify that accepted entries and scroll position survive and that Retry loads only the failed page.

## Atomic producer and link qualification

Race result acceptance with link publication. For 1, 10, 100 and 101 recipients, `FollowRecipientDeliveryIntegrationTest` expects three JDBC preparations with push enabled and 0, 1, 1 and 2 insert batches. A collision in the second batch rolls back the result and all new entries without sending. A push failure after commit preserves both.

## Current sporting and link visibility

Hide a match or withdraw its link. Match shows current availability on entry and the inbox catches up on its next ordinary read. A private inbox refusal removes affected entries immediately.

## Retention and current-obligation reconciliation

Use a controlled clock for the age boundary and disposable fixtures for older data. Verify that expiry still excludes rows after a failed cleanup and that reinstated data respects current erasure and visibility.

## After-commit push

Use the existing push tests to check permission refusal, stale destinations, partial delivery and maintenance. Verify [stage counts](contracts/README.md#push-diagnostics) with multiple matches, mixed outcomes and a delayed receipt. Confirm that rollback emits no handoff, transport errors preserve the inbox and neither stage exposes private targets or ticket IDs.

Run `PushDeliveryIntegrationTest` on disposable PostgreSQL. Verify the same SQL cost through F12 for 1, 10 and 100 owners. A withdrawal or re-follow during the first batch must take effect at device 101.

## Physical push preparation

In an authorized test environment, check permission, foreground and background receipt, and an old notification after account change. Record the platform and observed outcome.

## Original-account erasure

Reuse the [account erasure checks](../005-accounts-identity/quickstart.md#server-erasure) to verify removal of the erased account's entries and destinations while other accounts remain unaffected.
