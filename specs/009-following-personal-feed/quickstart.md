# Quickstart: validate following and the personal feed

Use [local setup](../../README.md#local-development), fictional accounts and synthetic matches. Run [affected checks](../../README.md#verification) and `npm run test --workspace=@blockout/mobile -- --runInBand src/features/following`. Keep database and native evidence separate.

## Contracts and access

Check the [contract](contracts/README.md) with two accounts and a guest. A public count reveals no private state. A refusal withdraws affected data. A replacement account retains no prior choice or response.

## Relationships and calendar

Follow both teams and their pool. The match appears once while any eligible origin remains. Check hidden targets, complete days and historical seasons. Distinct matches at the same time stay separate.

## Mobile journeys

Check representative iOS and Android journeys against the [shared accessibility scope](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity).

### Native recovery and accessibility

Follow and unfollow the exact target. Retry a failed relationship read. Lose a write acknowledgment and navigate away. Neither a return nor an account change replays it. An unavailable public count leaves the action usable.

### Home pager with an unavailable common read

Delay and fail account and season reads separately. Tap and swipe in both destinations. No extra shared read starts and dependent reads wait. Retry progress stays in the initiating tab. Recovery preserves a valid season and tab for the same account.

### Shared personal season boundary

Choose 2026/2027 on Home, then All seasons from Following. Check both headers (“2026/27”, “Toutes”, then icon only at compact width) and all four tabs. Exercise short and overflowing choices with enlarged text. Failed reads retain the choice. Successful omission reapplies the default. Search, Club and Notifications remain independent.

### Personal team and pool lists

Check [shared rows](../003-shared-quality/quickstart.md#sporting-rows) and alphabetical paging with namesakes in both lists. Under All seasons every row shows a season, even if all match. For one selected season only the control shows it. Open an exact target and return to the same selection and position.

Check tab recovery separately. Fail the initial Pools read, retry successfully and fail the next page. Teams stays usable and only a continuation failure retains visible rows with footer Retry. Empty lists offer Search.

### Integrated personal season and calendar

Check the [Home calendar](../007-sporting-consultation/quickstart.md#home-calendar) against the same selection as Following. Distinguish no follows, no matches and failure. Switch season or account during a delayed read and check that stale results stay out.

### Shared season and native Home presentation

Leave the four tabs at different positions. Switch by tap and swipe, cancel a swipe, then return from Following to Home. Verify the selected tab, date and fixed controls in both themes. Check the [F13 FR-039](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity) system scroll edge where available and permitted. Otherwise expect an opaque header with no simulated effect. Try reduced motion. Check the [Home bell and return path](../011-notifications-delivery/quickstart.md#essential-scenarios).
