# Quickstart: validate following and the personal feed

Use the [local development setup](../../README.md#local-development), fictional accounts and synthetic sporting fixtures. Run the focused backend and mobile tests:

```sh
./mvnw -B -ntp -pl apps/backend verify \
  -Dtest=FollowStateWebMvcTest,FollowerCountWebMvcTest,PersonalCalendarWebMvcTest \
  -Dit.test=FollowRelationsIntegrationTest,PersonalCalendarIntegrationTest
npm run test --workspace=@blockout/mobile -- --runInBand src/features/following
```

## Contracts and access

Start with the [following contract](contracts/README.md). Check current ownership and visibility, signed-out access and the distinction between public counts and private follow state.

## Relationships and calendar

Follow a match through multiple origins and remove them one at a time. The match appears once while any valid origin remains. Exercise current visibility, historical seasons and complete-day pagination.

## Mobile journeys

Use the real local follow action, Home and personal lists. Observe explicit follow and unfollow, confirmed feedback and application of the current account and target.

### Native recovery and accessibility

Exercise a failed follow read and explicit Retry. A lost write acknowledgement leaves deliberate recovery with the original action and must never replay on navigation or account change. Check reachable controls and safe retained content against the [shared accessibility scope](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity).

### Home pager with an unavailable common read

Fail the shared Home read. Observe the common recovery surface, retained selections and the same tabs returning after recovery.

### Shared personal season boundary

Change the season in one personal view. Other personal views share the selection and previous-season requests cannot replace the current result.

### Personal team and pool lists

Use the [shared row checks](../003-shared-quality/quickstart.md#sporting-rows) with teams and pools in two seasons. Verify both alphabetical sections under All seasons, including a section whose rows all belong to one season. Every row shows its season. Select one season and check that only the selector names it. Collapse and reopen one section without resetting the other. Check independent continuation, exact destinations and return to the same selection and position while the context remains valid.

### Integrated personal season and calendar

Use the shared seasonal selection through the [Home calendar](../007-sporting-consultation/quickstart.md#home-calendar) and lists. Check complete days, absence versus read failure, and safe owner or season changes during delayed work.

### Shared season and native Home presentation

Observe one representative Home flow on compatible iOS and Android clients. Check the [FR-008 Instagram action](spec.md#shared-season-and-navigation) with a valid build URL and with no URL. Home offers neither a support flag nor an announcement shortcut. Scroll to collapse and restore the whole brand row. Check refresh and ordinary back navigation without losing the selected season or accepted rows.
