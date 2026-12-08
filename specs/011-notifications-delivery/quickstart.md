# Quickstart: Verify notifications

Follow the [local setup](../../README.md#local-development) and [repository checks](../../README.md#verification). Use fictional accounts, follows and match events on disposable PostgreSQL. Read the [specification](spec.md) for the notification rules and the [contracts](contracts/README.md) for the API.

## Qualification boundaries

Use controlled provider responses in local tests. On a compatible native client, check a representative inbox, Match navigation and guest fallback, including enlarged text and failed reads. Reserve real push delivery and badge qualification for authorized test devices.

## Essential scenarios

- Verify that one eligible match event produces one entry for a follower with overlapping follows. Include an ineligible event and a follower who joins after selection.
- Open Match from the inbox, mark the entry read and exercise repeated or failed acknowledgement. The navigation and read outcomes remain independent.
- Change accounts with an inbox request in flight and verify that the previous account's entries never appear under the new account.

## Inbox traversal qualification

Page through entries with equal timestamps and retry a failed continuation. Verify that accepted entries and scroll position survive and that Retry loads only the failed page.

## Atomic producer and link qualification

Use the existing announcement transaction tests to compare concurrent result and link publication. A required inbox failure rolls back the affected match. A push failure after commit leaves the match and its inbox entry available.

## Current sporting and link visibility

Hide a match or withdraw its link. Match shows current availability on entry and the inbox catches up on its next ordinary read. A private inbox refusal removes affected entries immediately.

## Retention and current-obligation reconciliation

Use a controlled clock for the age boundary and disposable fixtures for older data. Verify that expiry still excludes rows after a failed cleanup and that reinstated data respects current erasure and visibility.

## After-commit push

Use the existing push tests to check permission refusal, stale destinations, partial delivery and maintenance. Push starts after commit and transport errors preserve the inbox.

## Physical push preparation

In an authorized test environment, check permission, foreground and background receipt, and an old notification after account change. Record the platform and observed outcome.

## Original-account erasure

Reuse the [account erasure checks](../005-accounts-identity/quickstart.md#server-erasure) to verify removal of the erased account's entries and destinations while other accounts remain unaffected.
