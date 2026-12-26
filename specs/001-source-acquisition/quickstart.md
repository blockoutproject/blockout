# Quickstart: validate source acquisition

## Prerequisites

Follow the [local development setup](../../README.md#local-development). Use synthetic supplier responses and a controlled clock. The [specification](spec.md) owns the expected behavior. The [#189](https://github.com/blockoutproject/blockout/issues/189) scenarios below describe acceptance checks for the corresponding implementation increments. Keep live qualification separate.

**Keep FFVB disabled outside controlled tests unless explicitly authorized.** The checks below describe the target. [Synthetic timings](#synthetic-ffvb-load) establish neither supplier permission nor live freshness. Use local origins, the actual collector and backend, generated HTTP clients and disposable PostgreSQL for acceptance claims.

Rehearse the incremental Liquibase XML upgrade on PostgreSQL 18.6 from the prior schema with existing controls, references, deadlines and accepted facts. Check lock duration, retained data and initial FFVB state. Stop the old collector before switching the backend. Start its compatible collector last. Rehearse restoring a compatible pair with FFVB disabled, retaining the additive schema and any restriction on resumption.

For a cold season, start with the three official entry lists and spread directory and menu reads over six hours. On a warm start reuse qualified links. For A66, change one link or round. Require prompt requalification of its scope without waiting for the old hourly or daily check. A successful discovery can finish before every individual comparison. Keep unsupported competitions outside the pilot.

## Boundary evidence

Run `npx nx run collector:test` from the repository root. Use the [disposable integration suite](../002-sporting-data/quickstart.md#collector-to-sporting-boundary) for the collector, generated HTTP client, backend and PostgreSQL boundary.

### Backend admission

With Docker running, check F01 on disposable PostgreSQL from the repository root.

```sh
npm run bundle:contracts
./mvnw -B -ntp -pl apps/backend verify \
  '-Dtest=com.blockout.backend.collection.**.*Test,!**/*IntegrationTest' \
  '-Dit.test=com.blockout.backend.collection.**.*IntegrationTest'
```

Exercise concurrent selections through the internal collection contract. Read every page of eligible needs without claiming work. Between choice and reservation, change the process, control revision, season, page or role. Reject stale or competing proposals. An uncertain reply permits no request. Hold the HTTP response and verify the database transaction has ended. Check that the selected roles alone can supply evidence, with the right owner and order. Reject misplaced sporting timestamps and late writes after completion.

For LNV, check that a free match can supply points during another phase's passage, that a reserved table blocks that read and that a grant cannot cross pools or matches. Compare statement counts within a page and check the detail cursor across pages.

## Discovery and professional adapter checks

Use fixtures with a valid seasonal root, an unrelated round and contradictory context. A qualified root can supply a catalog while the invalid contexts are refused.

### Passage order and publisher selection

Check admission before provider reads and preserve observation order across repeated reads of a shared resource. Verify that each applicable scope gets its own outcome.

In the [disposable integration suite](../002-sporting-data/quickstart.md#collector-to-sporting-boundary), verify one calendar submission per pool and read. Check the [identity and coverage cases](#shared-publication-decoding) through public sporting reads. A same-pool optional role explicitly allowed for one GET may supply a correction during a table check. It adds no priority, request or completion obligation. Refuse use for a neighboring pool or another GET. A due role is mandatory. For LNV, verify that match-specific attempts precede the final standings refresh and optional documents.

For the paired release, follow the [coordinated rollout procedure](../../MAINTAINING.md#verify-the-rollout). The [deployment workflow](../../.github/workflows/deploy.yml) updates the backend first and does not stop the old collector beforehand.

### Fast FFVB check during routine collection

For A50 and A63, keep catalogue work open on another binding. Start a primary passage with 601 synthetic pool references at 200 per page. Make two more eligible and let a winner open the sole follow-up for that control. Hold its required export pending between transfers. With both passages open, accept a late result. At the first choice from +4 minutes, verify that its confirmation competes. Make it lose to older work, then win on relative delay. Separately, let a previously scheduled confirmation fall due on a page awaiting its first primary read. Update priority in place. A pending GET or required export precludes a second GET. A need arising after the GET started stays due until covered by an eligible read.

For A60, accept a final observed at 16:00 with an unchanged table. Target calendar confirmation at 16:04 and table checks at 16:04, 16:12 and 16:30 with priority periods of 4, 8 and 18 minutes. Accept another final observed at 16:03. Its calendar confirmation is due at 16:07. The 16:04 read cannot satisfy it. Both finals share the original table deadlines. Verify coincident needs share one eligible read. A late successful check covers elapsed steps once. A failed attempt consumes none. An identical table verifies the read without resolving doubt. Check both residual doubt after the last step and cancellation on a consistent change. An earlier table cannot confirm a later score dependent on an export.

### Recently final matches with missing points

For A54, publish a self-contained total immediately. On a source with demonstrated support, add set points after three minutes. Delay the +4 confirmation to +5 and check that one read also serves the +5 to +15 minute points window. Preserve identity, total and a single eligible announcement. Repeat with an early +4 check still missing points and verify the +5 opportunity remains. Exercise the existing one-time release after a passage blocked all admission, capped at +30. Losing selection or an open passage alone cannot extend the window. Check a source without demonstrated support. Never hold a new total for optional points or make an unconditional export.

### Whole-control success during overlapping passages

For A55, A56 and A63, serve an initial role and a newly selected role from one authorized GET. Check one reservation and distinct evidence for each owner. Finish the primary first, then reverse the order. The supplement can accept another winner while open and closes when committed reads finish. Unselected proposals do not hold it open. Only full success of the original scope advances Suivi. Bilan retains the latest ordered outcomes. Repeat with an incomplete or interrupted primary and uncertain completion. Check LNV overlaps independently.

### Shared publication decoding

Give two synthetic pools individual links and a common division link. A menu alone proves nothing about equivalence. Compare only authorized reads before submitting disputed facts. Verify reuse for at least two distinct due pools when it saves a request. Prefer individual links at equal cost. Count requests to exclude hidden comparisons. A skipped read, network failure or uncertain acknowledgement leaves unexamined evidence intact.

For A07a and A59, use national, regional and departmental pages. Spread four pools across two admission pages. Check single-pass decoding, explicit rounds, matchdays, group boundaries, ordered teams, leading zeros and a changed club code under an unchanged name. When identities are sufficient, expect no CSV. Remove required codes and expect one targeted export per identical qualified selection. Only affected calendars may wait. Preserve the HTML time of independently verified tables and use the last indispensable document time for the consolidated calendar. After interruption, requalify the form and scope before another send. Reject a stale form, wrong season, conflicting or duplicate rows, missing group and truncated file. Keep certain neighbors in an explicitly incomplete calendar and the unresolved need due. Never infer identity from labels or broaden an export.

For A65, repeat a two-match calendar with and without explicit `colspan="1"` on the second row. Account for both fixtures, exemptions and presentation rows. An unrecognized match-like row makes coverage incomplete. Exercise a blank day, a conventional zero date and conflicting dates. An already needed export may supply a missing day only for a unique compatible match and time. Never use collection time as its date or erase a reliable date on conflict.

Change a matchday, group assignment, score or table on one link. Distinguish a first score after a blank from two conflicting values. Withhold the disputed change, preserve reliable values and suspend only affected sharing. Verify against the most precise source before correction. Reauthorize sharing only after a new comparison proves equivalence. An unreadable table cannot replace a verified table with an empty one.

For a focused replay run `FfvbSourceDiscoveryTest`, `FfvbCalendarTest`, `FfvbFactsTest`, `FfvbPassageTest`, `FfvbDemandTest` and `FfvbPublicationIntegrationTest`. Check the role permissions with `CollectionAdmissionIntegrationTest` and the retained-pair upgrade in `DatabaseConfigurationIntegrationTest`. In the [local sporting boundary](../002-sporting-data/quickstart.md#collector-to-sporting-boundary) run `CollectorSportingBoundaryIntegrationTest` methods `correctsOnlyVerifiedFfvbFixtures` and `preservesIndependentFfvbStandings` plus `CollectorPartialSuccessIntegrationTest.preservesCommittedScoreWhenFinalizationFails`. Use the same public match ID for all three score versions. Verify a standings-only penalty, one calendar write after a lost reply and the committed score alongside unconfirmed absence reconciliation.

### Source preparation and seasons

Exercise valid qualification, a refused source and a closed season. Verify that closing admission retains accepted sporting reads.

### Professional sources

Use synthetic professional calendar, standings and detail responses. Check that absent or ambiguous documents leave other useful facts available.

## Club and geocoding

Use controlled club and geocoding responses. Check that a stale result cannot replace a newer accepted locality.

## Core scenarios

Cover accepted, stale, refused and partial observations with synthetic calendars and results. Check retained sporting facts through their owning reads.

## Collector partial success and absence

Compare partial coverage, a suspicious disappearance and complete accepted coverage. Recheck a doubtful link and withhold uncertain withdrawals. Only proven complete coverage can establish absence within its qualified scope. When required finalization is unconfirmed, preserve accepted rows without claiming reconciliation or whole-passage success. Exercise a case where finalization does not apply.

### FFVB match documents and published results

Test document eligibility separately from score publication. Keep the accepted score available when the document is missing or unavailable.

## Contract and native validation

Use the [canonical contracts](contracts/README.md) and [repository verification targets](../../README.md#verification). Use a local native client for changed mobile journeys and the [shared accessibility requirements](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity).

### Suivi and Bilan

Compare current controls and recorded scope outcomes with synthetic partial and complete runs. Distinguish an unavailable status from a successful empty result.

### Sources and season activation

Verify refusals for unsuitable sources and confirm that approved source actions respect season state and operator permissions.

## Ordered uncertainty cases

Apply score corrections A → B → A and a table-only penalty. Check stable identity, ordered effects and official ranking order through the API. Interrupt acknowledgement before and after acceptance. Inspect available evidence and let the next eligible read resolve uncertainty. Verify no blind write replay, invented success or duplicate announcement.

## Paired collector and backend rehearsal

Run compatible local revisions against a disposable migrated database through the [collector integration suite](../002-sporting-data/quickstart.md#collector-to-sporting-boundary). Verify that the retained match identity, result and set points survive a version switch.

## Provider concurrency and season closure

Exercise simultaneous seasons and controls, then pause or close one season. Refuse new rights there, complete only permitted work and close unserviceable scope as incomplete. Under repeated saturation verify independent LNV progress and renewed eligibility of deferred controls (A57).

## Explicit cycle interruption

Interrupt a synthetic run and verify that completed facts survive while further work follows the current run's eligibility.

## Operational diagnostics

Review synthetic diagnostic states through the app or test suite. Keep hosted records in private operating documentation.

### Provider selection and routes

Use the [startup settings](../../apps/collector/.env.example). `BLOCKOUT_ACQUISITION_FFVB_ENABLED` defaults to `false` and controls discovery, candidate validation, competitions and club sheets together. LNV and IGN default to enabled. Each corresponding `_PROXY` accepts a fixed HTTP endpoint or stays empty for direct access. Re-enabling a provider does not lift a suspension.

For A61, run `ProviderSelectionIntegrationTest` for all eight activation combinations. Check the client count and `collection.family.enabled` for each family. Disabled controls and validation candidates stay unclaimed while recovery sees earlier cycles. In `LoggingIntegrationTest`, verify the five-minute `collection_schedule` events still report enabled controls in active seasons, including busy controls and pending manual requests. Measure due needs separately.

Use synthetic origins and loopback proxies in `ProviderProxyIntegrationTest`. Exercise all eight direct or proxy combinations for FFVB, LNV and IGN. Include shared and separate gateways, discovery, candidate, calendar, export, club and document requests, both geocoding lookups, redirects, retries and failures without direct fallback. A refused tunnel must leave the generated ingestion client able to reach its local server directly. Verify both sports clients’ headers in `ProviderHttpClientIntegrationTest`. Loopback establishes client behavior. Actual Gluetun routing requires a separate check at the gateway.

In the [Grafana measurements](plan.md#grafana-measurements), reconcile the logical export counter with `collection.provider.exchange` filtered by `provider=ffvb` and `operation=export`, including redirects and retries. A scoped POST shared by four pools counts once. A missing form increments only the unavailable outcome. A club lookup POST does not count as a CSV. Independent entry reads use `operation=current_entry` across redirects and retries.

Compare an origin refusal with a tunnel refusal and a connection failure. Only the origin refusal supplies an origin HTTP status. Have the proxy refuse CONNECT with a 403 or 407 and leave its response body open. Confirm that the client reports the refusal status and releases the connection without waiting for the body. Keep all diagnostics independent of the endpoint names.

For a failed TLS handshake, expect one connection failure with `status=no_response` and no origin exchange. Check `tls_certificate` for a certificate or path failure, `tls_eof` for an unexpected end of stream, `tls_timeout` for a socket timeout inside TLS and `tls` for an unrecognized cause. A socket timeout outside TLS remains `timeout`. An end of stream does not identify which peer closed the connection.

### FFVB request budget and rollback

Use a controlled clock, loopback origins and one shared FFVB pilot setting for A58 and A64. Check one transfer at a time and at least 14 seconds between actual starts across all seasons and request families. Include manual imports and standalone reads. Hold a slow response, then idle the collector. No saved starts or faster mode is available. Waiting for an ordinary turn is neither refusal nor failure.

Run `FfvbSelectionTest` with active pages, a redirect, a club sheet, discovery, validation and an import across two seasons. With controlled time the fourth active read can leave a shared export pending. At 56 seconds the older monitoring need wins. At 70 seconds the export can win again. A CSV retained after its calendar's points window expires must still compete as background work without borrowing a served table's urgency. Use `AcquisitionSchedulerTest.preservesBlockedFfvbPassage` for concurrent one-minute and five-minute polls during a held cycle. Check LNV progress before release and a single completion afterwards.

Refuse a menu, club sheet, candidate validation and export locally before transmission. Count no physical start or fifth turn. Preserve deadlines, sharing evidence and pending candidates. Refuse the initial validation before and after the reservation. Verify that only a proven non-send preserves the same eligible pending candidate after admission. Contrast with interruption or an unknown outcome. Check the candidate revision before and after a local refusal. Repeat after an emitted redirect. That validation has already started and cannot be returned as unsent. If the route fails before a club form, manual export or validation, expose the retry time and preserve the original deadline. A local refusal alone cannot postpone menu or club work. A verified GET and its independent standings remain valid when its export is refused. Distinguish a failed connection to the chosen route from an origin response. Verify neither hidden retry nor direct fallback.

Simulate the following incidents only on local origins. Check the request count at the peer and independent LNV progress throughout.

| Fault                                                                                | Expected evidence                                                                                                                                                                       |
| ------------------------------------------------------------------------------------ | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 429 on an export with the response body held open                                    | Stop new FFVB starts at the headers. Count the exchange. Exercise seconds and absolute dates in `Retry-After` and preserve the latest bound on repeated instructions.                   |
| 429 without usable delay, 401, 403, unexpected redirect or changed access conditions | Suspend until reviewed and explicitly authorized. Verify no restart after a minute.                                                                                                     |
| 503                                                                                  | Suspend, honor any instruction and delay, and require controlled resumption.                                                                                                            |
| Slow connection or body                                                              | Check cancellation through body completion at 15 seconds for HTML and 40 seconds for exports, excluding budget wait. Release only after termination.                                    |
| Transport failures                                                                   | Check scope delays of at least 1, 5 and 15 minutes from each failure. Three consecutive supplier failures suspend FFVB globally. Keep original urgency separate from retry eligibility. |
| Invalid content, including HTTP 200                                                  | Report the first fault. Isolate the scope on two successive structural failures or removal and recheck the menu. Preserve reliable facts.                                               |

With four verified tables due at the last reminder, return a two-minute 429 on the first. Keep the other three unattempted and all uncovered checks pending. Restart during the pause and repeat with calendars. Verify that retained deadlines, next allowed start, fifth-turn position and failure count survive process replacement. On expiry of a usable delay with access still allowed, use one ordinarily due read on the selected route. Resume at the pilot pace only after a valid response. A fresh refusal suspends again.

Interrupt between reservation and outcome. While F01 is unavailable or transmission remains uncertain, verify zero new starts. Before authorized recovery confirm the former sender has stopped and respect all known bounds. Test the authorized backend operator action separately from season resumption, a collector restart and an unauthorized attempt. Release blocked work on indefinite suspension without discarding useful evidence or granting success.

Run `./mvnw -o -B -ntp -pl apps/collector verify` with the local prerequisites. For rollback use the [paired rehearsal](#paired-collector-and-backend-rehearsal). Verify that a version change cannot resume restricted traffic.

### Provider schedules and rollback

Exercise the same control and outcome operations for two independently configured providers. Choose a different interval for the second provider in tests only. Hold one reservation, suspend it, replace the process and let the other provider continue. An unknown profile, missing access state, stale revision, disabled module or absent proof grants no new request. Vary only the reader's schedule on identical facts. The next request must change without changing F01, its routes or the accepted scope.

Reject a report that backdates a probe to before its reservation. Lose the reply after sending and verify restart cannot clear the uncertainty. Record a rejection at +4:59 received at +5:02, then at +5:00 exactly. Only the latter consumes the extra points attempt. Rotate the cycle and repeat. Revoke a shared link between selection and a continuation and verify that no other qualified individual reference is lost.

Check the [provider safety limit](../../apps/backend/src/main/resources/application.yaml) separately from the FFVB schedule in the collector. Exercise A23 with a controlled clock. At H−30 minutes check a fixture with a reliable start unless an equivalent verification is less than 30 minutes old. Test H+45, +180 and +300 minutes and both sides of each boundary. Check four-minute, then ten-minute, then hourly monitoring for unfinished matches. An uncertain start must not create a midnight fast window. Check hourly monitoring and the 24-hour exception for a verified empty calendar. Its table keeps its own schedule.

Start a successful four-minute check at 14:45:02. Even if it needs an export, the next ordinary deadline is 14:49:02 from that GET. Record the later document time separately. Wake at the next known need when the budget allows. Check the minute fallback for unannounced work and the five-minute operating report. Neither rounds the deadline nor queues missed ticks. Repeat with a redirect at 14:45:02, the useful GET at 14:45:16 and the required export at 14:45:30. Count three starts. The next ordinary check is due at 14:49:16. A check due at 14:45:20 remains outstanding. Repeat after correction, withdrawal, restart and overlapping fixtures. Confirmation starts from the observation time once the backend confirms a final.

LNV keeps its existing five-minute grid, phase windows, individual detail reads and local quiet hours. Include a zone with a clock change, a quiet interval crossing midnight and an explicit manual request. Preserve prior configuration for rollback. Rehearse restoring a compatible collector and backend pair with the existing rollout procedure.

### Compare coverage, requests and freshness

Use identical fixtures and eligibility for each run. Include the six-hour discovery sweep, an empty link, an eligible pool without a reliable start, manual work, competing seasons and repeated worker saturation. Check LNV separately.

Replay A62 on loopback through the [paired rehearsal](#paired-collector-and-backend-rehearsal). Compare a single wave immediately after a scan with sustained demand. For each [wave](#synthetic-ffvb-load), include separate table reads, rechecks, discovery, club traffic, redirects and retries in the total. Count physical requests once at the peer and explain discrepancies with transport evidence. Verify equal eligible coverage before comparing costs.

For [SC-011](spec.md#measurable-outcomes), timestamp availability on each synthetic source, due time, start, HTML receipt, required export receipt, verification, acceptance and first public API visibility. Measure scores and official tables independently by level, including corrections. Record display, notification decision and device receipt only where observed and expected.

Evaluate the 95% goal for acceptance within five minutes over all eligible changes whose windows have elapsed. Include misses. Show sample sizes, pending work, open windows and median and p95 delays for observed changes. If publication time is unknown, use the last comparable absence N and first presence P. Acceptance at A gives a delay between A − P and A − N. An upper bound within five minutes qualifies. A lower bound above five minutes is late. Report overlapping bounds or missing evidence as indeterminate. Never credit an unmeasured delay as a success.

Check the [observed control counts and calendar reads](../003-shared-quality/contracts/README.md#sporting-diagnostics) separately. Use the FFVB collector deadlines and the minimum spacing from F01. Check the LNV schedule and time zone in the backend settings. Compare collector `collection_schedule` skips and saturation with backend `collection.admission.duration` and collector `collection.provider.exchange` counts. Match the provider and window before interpreting totals. Exchanges include retries and redirects.

### Synthetic FFVB load

Use 100 simultaneous scores and 100 official tables available in HTML. Compare 25 shared pages of four pools with 100 separate pages. In the export variants every score on a page requires its one CSV. With an immediate first start and no other work, start number r cannot precede `(r − 1) × 14 s`. These are ideal lower bounds before response or integration time.

| Pages        | Initial GET + POST | Earliest start needed for score 95 | Earliest last start |
| ------------ | ------------------ | ---------------------------------- | ------------------- |
| 25 shared    | 25 + 0             | 5 min 22 s                         | 5 min 36 s          |
| 25 shared    | 25 + 25            | 10 min 58 s                        | 11 min 26 s         |
| 100 separate | 100 + 0            | 21 min 56 s                        | 23 min 06 s         |
| 100 separate | 100 + 100          | 44 min 06 s                        | 46 min 26 s         |

At most 22 starts fit in five minutes. Even the cheapest isolated wave can reach at most 88 scores and 88 tables by then. Measure table availability independently when scores need an export. Repeat with slow responses and sustained waves every four minutes for 30 minutes across two seasons. Delay tables by four minutes and add discovery, a two-minute 429 and corrections. Check pending work, coverage and actual acceptance through the real boundary.

#### Reproduce the local comparison

Run `FfvbPublicationIntegrationTest` for exchange counts and the held response with immediate synthetic grants. To measure elapsed time, use the [paired rehearsal](#paired-collector-and-backend-rehearsal) with the packaged backend and disposable PostgreSQL. Keep its database, authentication and opt-in settings. For each profile use these additional Maven options, replacing the profile with `25-html`, `25-csv`, `100-html` or `100-csv`.

```sh
'-Dit.test=CollectorSportingBoundaryIntegrationTest#measuresFfvbWave' \
-Dblockout.qualify-ffvb-wave=25-html
```

Each profile publishes 32 national, 32 regional and 36 departmental scores and official tables together just before selection. The fixture supplies previously verified shared references for 25-page profiles. It isolates the first scan by excluding discovery and already verified roles from candidate facts. It drives one real collector decision at its scheduled time. F01 grants, HTTP exchanges on loopback, parsing, F02 integration and public HTTP reads use the application code. The four isolated scans incur zero additional requests for discovery, retries, clubs or rechecks. The test compares the exact requests, reported starts and spacing, registry counts, pool identities and accepted rows. Never use a provider or shared database for this exercise.

Group the synthetic `A62` output by profile, level and role. From publication, `observedMs` ends at receipt of the required document, `acceptedMs` at the F02 acknowledgement and `publicMs` at the first successful public check after the wake. That last value bounds visibility from above. Source publication, device display and notification latency outside this simulation remain unknown. Count all 100 eligible changes per role. Sort each delay independently and take rank ⌈p × n⌉. An absent observation cannot count as on time.

#### Local evidence

The following local run used Java 25, PostgreSQL 18 and an isolated loopback peer per profile. All 400 scores and 400 tables were accepted and verified publicly. Zero roles were missing or indeterminate at completion. The four scans made 375 physical starts in total, each at least 14 seconds from the previous start on the same bench. All durations below are seconds from simultaneous availability. Read each pair as median / p95.

| Profile  | Role   | Starts per scan | Accepted by 300 s |           Receipt |        Acceptance |      Public check |
| -------- | ------ | --------------: | ----------------: | ----------------: | ----------------: | ----------------: |
| 25-html  | Scores |              25 |            88/100 |   169.13 / 323.82 |   169.20 / 323.91 |   169.36 / 324.05 |
| 25-html  | Tables |          Shared |            88/100 |   169.13 / 323.82 |   169.29 / 323.99 |   169.35 / 324.06 |
| 25-csv   | Scores |              50 |            44/100 |   353.32 / 663.07 |   353.38 / 663.16 |   353.46 / 663.21 |
| 25-csv   | Tables |          Shared |            44/100 |   339.24 / 649.00 |   339.33 / 649.06 |   339.40 / 649.11 |
| 100-html | Scores |             100 |            22/100 |  690.15 / 1323.35 |  690.19 / 1323.38 |  690.24 / 1323.41 |
| 100-html | Tables |          Shared |            22/100 |  690.15 / 1323.35 |  690.21 / 1323.39 |  690.23 / 1323.40 |
| 100-csv  | Scores |             200 |            11/100 | 1395.12 / 2659.68 | 1395.16 / 2659.72 | 1395.18 / 2659.74 |
| 100-csv  | Tables |          Shared |            11/100 | 1381.06 / 2645.61 | 1381.09 / 2645.64 | 1381.12 / 2645.66 |

Both roles had the same five-minute counts in this run.

| Profile  | National | Regional | Departmental |
| -------- | -------: | -------: | -----------: |
| 25-html  |    32/32 |    20/32 |        36/36 |
| 25-csv   |     8/32 |     0/32 |        36/36 |
| 100-html |     0/32 |     0/32 |        22/36 |
| 100-csv  |     0/32 |     0/32 |        11/36 |

The fixture orders otherwise tied pages by synthetic references. These differences do not estimate geographic service quality. The 95% goal is missed even with the cheapest profile. A table available in HTML can be accepted one slot before a score requiring CSV.

In a separate 30-minute paired experiment one season used the same 25 shared pages and actual confirmation history. Every four minutes the peer alternated winners and varied set points, then changed the official points a wave behind. The second response took five seconds and the ninth start returned a 120-second 429. Discovery was excluded. Of 101 starts, 100 returned pages. Within closed windows F02 acknowledged 392/700 score versions and 356/600 table versions in time. Public reads confirmed them. Count 308 and 244 missing versions respectively, including overwritten corrections. A further 8 score versions and 8 tables were visible in open windows. The p95 for received versions alone excludes the missing versions.

The three further gaps between arrivals at the peer lasted 99.20, 113.30, 113.29 seconds. At both wakes in each gap the collector had no due work. The next request arrived about four minutes after the preceding read of that same page. On 15 occasions a missed intermediate version left the same winner and set total with different points. A points-only correction did not trigger a new final confirmation. Check `CollectionAdmissionIntegrationTest.acceptsSetPointCorrectionWithoutAnotherFinal` independently. These pauses do not establish spare capacity. The four named profiles reproduce only the isolated scans.

For the sustained selection test run `FfvbLoadTest`. Two simulated seasons share a clock with 100 pools changing every four minutes for 30 minutes. Tables trail by one wave. Each new read injects a fresh confirmation need. The scenario supplies a slow response, two menus and one refused ninth start followed by 120 seconds of suspension. The 121 starts include the menus and refusal. With grouped pages the selector sees 440/700 score versions and 412/600 table versions whose five-minute windows have closed. Individual pages yield 110/700 and 103/600. A further 32 or 8 versions of each role are seen in still-open windows. At cutoff 32 versus 83 pools have overdue roles, with maximum delays of 108 versus 1,158 seconds. This test exercises selection and visibility of versions at the source. It cannot measure F02 acceptance or persist the history of unresolved tables.

`CollectionAdmissionIntegrationTest` opens 601 primary calendar roles and adds two to one follow-up. It checks both completion orders and stale authority. `FfvbLoadTest` separately checks a confirmation competing with 600 other pages. Run the paired `CollectorSportingBoundaryIntegrationTest` without a wave profile for lost acknowledgements, corrections, independent tables and `recoversFfvbAccess`. The latter returns 429 with 18 and 15 second instructions on loopback. A replacement collector must wait for the later bound. The early attempt emits nothing. Two physical requests, one throttling event and one successful probe reconcile with F01. Check indefinite holds and route isolation with `ProviderAccessIntegrationTest`, `ProviderHttpClientIntegrationTest` and `ProviderProxyIntegrationTest`.

In `CollectorUncertaintyIntegrationTest.separatesUnconfirmedOutcomeFromCommit`, lose the outcome response before and after the backend commit. Check one physical request and no replay after replacement. Without the commit the reservation remains unresolved. After commit the recorded start and spacing survive. In `CollectionAdmissionIntegrationTest.fencesQueuedReservation`, commit runtime replacement ahead of a waiting reservation. The old request must receive no right to send.

### Grafana verification

Reconcile [registry signals](plan.md#grafana-measurements) by emitting service. Check `collection.ffvb.access.suspended`, `collection.ffvb.access.next.start.time`, `collection.ffvb.admission.start.delay` and `collection.integration.delay` on the collector. Keep the FFVB demand, acquisition age, missing checks, unresolved tables and export delay on that service as well. F01 admission duration stays on the backend. A local registry proves emission only. Validate the active service filters, exported names, bounded dimensions and actual dashboard delivery separately before enabling collection.

Compare the sum and count of each distribution over the same interval. Keep the ratio undefined if no sample was recorded. Derive percentiles only from individual observations or suitable histogram buckets. The integration timer includes confirmed unchanged handoffs. It cannot count source versions missed between reads. Admission selection and transaction completion are included in preparation. Compare guard plus preparation with the enclosing operation.

For A66, check a periodic selection spanning several pages. Compare free, committed and served needs by level and role. Count one overdue confirmation once per evaluation. Ten identical observations of one overdue role give a mean demand of one. Compare `collection.ffvb.admission.last.success.time` with `collection.ffvb.admission.oldest.delay`. The time is unknown until the first complete evaluation. An empty evaluation advances it. A failed page leaves it unchanged. Distinguish zero demand, a failed evaluation, a poll without evaluation and missing telemetry.

With `FfvbPassageTest` compare the existing `collection.ffvb.export` count by reason and outcome with `collection.ffvb.export.delay`. An unavailable form increments only the counter. Two equivalent forms in different field orders still produce a single POST and one delay sample. Keep the table's original HTML time. An export that supplies no usable rows leaves the pool's evidence time unchanged.

Use `ProviderHttpClientIntegrationTest` to compare physical GET and POST starts with logical fetches. A pre-send refusal adds no exchange. A 429 adds a throttling event and the corresponding exchange. Separate gateway failures, local refusal, ordinary waiting and cancellation. Check that failed exports affect dependent calendars only and malformed IGN data remains distinct from a valid empty result. Report each error once where its impact is known, with bounded categories and no provider content, addresses or private identifiers.

Compare successful check age, absent timestamps, incomplete coverage and unresolved table counts. A successful identical table refreshes verification age without proving incorporation of a score. A timeout does neither. Measure due-to-start, HTML-to-export and observation-to-acceptance delays separately.

Check the [measurement definitions](plan.md#grafana-measurements) locally through the registry and Alloy filters, including `collection.family.enabled`, active controls, suspension cause and next permitted start. Reconcile a synthetic wave, missing table and 429 with the peer and backend. During suspension retain unserved demand and distinguish stale measurements from a fresh evaluation. Verify that telemetry failure does not alter admission. Check hosted dashboards only during authorized qualification.

After local checks, propose separately authorized qualification on one standard championship per level. Confirm actual gateway routing, metrics delivery, a real change and its public visibility. Never induce a supplier refusal. Compare equivalent activity, eligible coverage and local time at the same pace. Record requests, bytes, database and process load, queueing delays, errors and skipped work. Keep hosted evidence private. Investigate lost coverage or slower corrections before promotion.

### Bounded preproduction qualification

Use a controlled origin first. Start with three approved source and pool pairs and extra work outside the selection. Compare the full menu acknowledgements with the original catalogues. Count network starts at the peer, including the first probe and any required export. Compare them with durable outcomes, the six separate roles and the public API. Exercise a failed probe before transmission, a missing or changed pool, a partial menu with a continuation, an uncertain result and a late wake. Verify that termination leaves LNV operating and that a replacement cannot spend the original authority.

Use the collector profile `ffvb-pilot` for one registration only. Keep the ordinary enable switch off. Supply `blockout.ffvb-pilot` with the expected post-registration `revision`, the current absolute `starts`, the additional `limit`, the exclusive `expires-at` instant, the active `control-id` and `pools` keyed by national, regional and departmental level. Supply these values together through deployment settings. An HTTP gateway must be configured. A stale registration or mismatched count cannot start a transfer. The ordinary reader remains disabled after the profile is removed.

For the approved preproduction session, retain the previous configuration, confirm an exclusive collector, permitted provider access, proxy, identity, current restrictions and recovery authority. Never publish live inputs. Keep the ordinary FFVB reader off. A session is finite even when its last transfer succeeds. Compare the last access gauges with the backend, including any suspension if the probe fails. Restore the disabled configuration afterwards. Check for an outstanding reservation before any further recovery. Report startup cost separately from detection of a genuine sporting change.

### Admission timing

Check first and subsequent opportunities, stale choices and refused admissions. Compare [target selection and transaction completion](plan.md#admission-timing) on disposable PostgreSQL at equal scope. Measure projection pages, rows, statements and elapsed time separately from reservation, outcome and handoff. Increase the number of eligible needs and place the winner on the final page. A failed page cannot yield an empty or partial selection.

### Publication read qualification

Use [shared publication decoding](#shared-publication-decoding) and [ordered uncertainty](#ordered-uncertainty-cases) together. Compare calendar and table verification times with submission order and retained API values. Reject any supposed gain from skipping identity checks or losing coverage.

### Scheduling fairness and load

On ordinary starts, compare lateness divided by period at the instant of choice. A two-minute delay on four minutes ties 30 minutes on an hour. Check active, monitoring, discovery, supplement, then oldest due time and stable link order for ties. Keep both hourly and fast needs for the same page. At 30/60 versus 0/4 monitoring leads. Four minutes later 4/4 beats 34/60. Keep the first known deadline across evaluations. Also test a mixed page on the fifth turn. A due active need makes that entire page active even if it includes older monitoring. Only a separate, ready background page can take the reserved turn.

Start active GETs at 0, 14, 28 and 42 seconds. A required CSV from the fourth inherits urgency and competes again. Give the oldest ready background read the fifth start at 56 seconds. Allow the active CSV at 70 seconds if it wins. Repeat with the CSV itself the oldest ready background need, then with no background work. Include menus, expected redirects and retries. Every physical attempt counts, even on failure. No nested request may bypass selection.

## Bounded initial reconstruction

Check initial acquisition with synthetic historical fixtures and verify announcement behavior through the [transition specification](../014-v1-v2-transition/spec.md).
