# Data model: following and personal feed

[F06](spec.md) owns these meanings. [F02](../002-sporting-data/data-model.md) owns sporting identities and viewability; [F05](../005-accounts-identity/data-model.md) owns accounts and erasure.

## Persisted associations

| Entity     | Fields and relationships              | Constraints and lifecycle                                                                                                             |
| ---------- | ------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------- |
| TeamFollow | UUID id; accountId; seasonal teamId   | Non-null foreign keys and unique(accountId, teamId). One confirmed relationship; no implicit pool or club follow.                     |
| PoolFollow | UUID id; accountId; contextual poolId | Non-null foreign keys and unique(accountId, poolId). Following one pool does not follow another phase/tour or its teams individually. |

Use the unique account/target indexes for owner reads and indexes beginning with targetId for counts and eligible-recipient reads. No mutable name, season, public count, client timestamp or notification state is copied into the relations. The target supplies its sporting context.

True from absence creates a UUID; repeated true retains it. False removes the row; repeated false has no effect. Re-follow creates another UUID, so consumers can distinguish a new relationship without retaining deleted rows. No audit history, negative-state row or version ledger.

F06 explicitly removes both associations before account deletion in the same local transaction under F05's account lock. Never cascade a follow removal into a sporting target. Sporting hiding/restoration preserves associations and only changes their visibility in reads. A newly established account receives a new identity and no old relationships. F14 does not import V1 personal follows.

Follow [F13's predeployment schema lifecycle](../003-shared-quality/plan.md#runtime-data-and-consistency): keep the current follow tables, keys and indexes in the initial Liquibase XML definitions for fresh disposable V2 databases, without alteration changeSets. Application startup validates the schema and performs no initialization or reset.

## Derived read models

| Read              | Derivation and invariants                                                                                                                      |
| ----------------- | ---------------------------------------------------------------------------------------------------------------------------------------------- |
| Follow state      | Boolean existence for the original account and a viewable target; false does not require a stored row. Unknown/hidden targets are not exposed. |
| Follow list       | Viewable targets joined to their current F03 summaries, optionally restricted by sporting season; stable effective-name/UUID order.            |
| Follow options    | Distinct eligible catalog/follow seasons and the ordinary default; absence of default means All seasons.                                       |
| Follower count    | Number of existing relations for the target, independent of personal display filters; no follower identities or estimated zero.                |
| Personal calendar | F03 match projection selected by an eligible followed participant or pool. Each match appears once even when several follows select it.        |

The calendar response couples hasAvailableFollows for the selected season with the F03 calendar under one consistent transaction. False means no viewable follows in that selection, not no persisted history; true with empty days means no eligible matches in the requested portion/category.

## Ephemeral mobile context

Query shares confirmed data and retains still-authorized pages/cursors while their scoped Error card owns presentation. Each mounted native mutation owns its pending/error state without changing the confirmed label until success. The public count’s static unavailable presentation derives from its failed read; it adds no separate count state or retry operation. Independent controls or visits may submit the same desired-state target while one is pending, without a shared guard or queued tap. The mounted native-principal/private-client lifetime isolates session data; keys distinguish original account/target and, for lists/calendar, season/category/time zone. Home, Following and the personal season sheet share one in-memory choice. Search, Club and Notifications remain independent. Successful options omission applies ordinary shared-choice fallback without traversing retained exact-season/All-seasons collections. Public sporting projections may remain old until their own ordinary read or foreground refresh; their destination opening checks current server authority. Actual private refusal and account departure still withdraw forbidden data. A selected-season data error starts no options read. No persistent cache, per-match selection provenance, invalid-season registry, event log or private state inside public sporting DTOs.

F07 selects the confirmed account union once for an allocating event and checks a current qualifying follow at send through the in-process boundary. Re-following creates a new relation UUID under F06, but an already selected account can qualify with that current relation; F07 carries no captured relation IDs or continuity requirement. The displayed season is not a delivery preference. Notification records and lifecycle remain in the [F07 model](../011-notifications-delivery/data-model.md); F06 adds no historical audience snapshot.
