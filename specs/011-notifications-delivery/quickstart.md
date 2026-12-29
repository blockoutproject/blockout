# Quickstart: Verify notifications

Use [local setup](../../README.md#local-development) and [repository checks](../../README.md#verification) with fictional accounts and disposable sporting data. Run `npm run test --workspace=@blockout/mobile -- --runInBand src/features/notifications`.

## Qualification boundaries

Use controlled inputs locally. On native iOS and Android, verify the inbox, Match and guest fallback. Record build, appearance, text scale, controlled inputs and limits. Actual push delivery and badge effects require authorized devices.

## Essential scenarios

- Verify that one eligible match event produces one entry for a follower with overlapping follows. Include an ineligible event and a follower who joins after selection.
- Open the Home bell with push permission denied. Check that the selected season does not filter entries. The bell has no count. Opening the list marks nothing read. Guest entry leads to Search.
- Tap an unread team name, return, then tap the same entry’s score or video label after confirmation. Expect two visits to Match, one PATCH and one invalidation. Back restores the list, then Home’s tab, season and position.
- Check that a failed acknowledgment leaves Match accessible. A system tap opens the authorized Match directly, without adding the inbox to the return path or marking another account’s entry.
- Change accounts with an inbox request in flight and verify that the previous account's entries never appear under the new account.

## Sporting copy

Check the [four families](spec.md#sporting-notification-wording) and official `F/P`. Missing required facts suppress only the push and record the reason. A corrected start, final result or link withdrawal preserves the selected push family. Refresh hides withdrawn video labels and removes “Direct” after a final result.

Compare collapsed and expanded system messages with the inbox. The push identifies the event, then the match. Verify `Score final : F/P.` in the push and `F/P` in the inbox.

Check two long names and enlarged text in both themes. The receipt label aligns left beneath both names. The block stays vertically centered between round logos and the score or “Direct”/“Replay”. Compare the score color with Match. Only unread names are bold. Each row has one accessible Match link announcing the state and full local date, year and time. Check loading, empty and failed reads.

## Inbox traversal qualification

On PostgreSQL, keep one mark uncommitted. A second account must be able to commit its own mark for the same match or another in that pool. Check that repeated PATCH requests return 200 while authorized and that a waiting mark respects concurrent loss of visibility, purge and erasure.

Use local days 0, 1, 2, 6 and 7 across a clock change. Expect “Aujourd’hui” with a short age, “Hier” without a line or gap, “7 derniers jours” for 2 and 6, and “Plus tôt” for 7. Both older groups show short dates. Omit empty periods.

Page across a period and equal timestamps. Keep one heading and stable order. Retry a failed continuation without losing entries, moving position or marking anything read.

## Atomic producer and link qualification

Race result acceptance with link publication. For 1, 10, 100 and 101 recipients, `FollowRecipientDeliveryIntegrationTest` expects three JDBC preparations with push enabled and 0, 1, 1 and 2 insert batches. A collision in the second batch rolls back the result and all new entries without sending. A push failure after commit preserves both.

## Current sporting and link visibility

Hide a match or withdraw its link. Match shows current availability on entry and the inbox catches up on its next ordinary read. A private inbox refusal removes affected entries immediately.

## Retention and current-obligation reconciliation

Use a controlled clock just before and at 29 elapsed days. Exclude expired entries on opening and resume, including offline or after cleanup failure. Restored data respects erasure and visibility.

## After-commit push

Use the existing push tests to check permission refusal, stale destinations, partial delivery and maintenance. Verify [stage counts](contracts/README.md#push-diagnostics) with multiple matches, mixed outcomes and a delayed receipt. Confirm that rollback emits no handoff, transport errors preserve the inbox and neither stage exposes private targets or ticket IDs.

Run `PushDeliveryIntegrationTest` on disposable PostgreSQL. Verify the same SQL cost through F12 for 1, 10 and 100 owners. A withdrawal or re-follow during the first batch must take effect at device 101.

## Physical push preparation

In an authorized test environment, check permission, foreground and background receipt, and an old notification after account change. Record the platform and observed outcome.

## Original-account erasure

Reuse the [account erasure checks](../005-accounts-identity/quickstart.md#server-erasure) to verify removal of the erased account's entries and destinations while other accounts remain unaffected.
