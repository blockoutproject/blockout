# Research: acquisition and source operations

## Scope and evidence

[F01](spec.md) owns acquisition behavior. [F02](../002-sporting-data/plan.md) owns sporting integration and [F12](../013-administration-app-configuration/plan.md) owns authorization. Supplier samples inform supported formats. Keep raw samples and live qualification records in the authorized operating documentation.

## Ownership of collection decisions

A correction observed at 16:02 can require a check at 16:06. The durable fact is the accepted correction at 16:02. The four-minute rule belongs to the reader. A contract returning only the deadline would make each source cadence a backend release and would lose the cause needed to recalculate after restart. A passive ingestion endpoint alone cannot prevent a stale sender, enforce season closure or remember a refused request. Keep F01 as the common authority on accepted facts and access. Keep the next decision in the enabled adapter.

Do not hide the former dispatch policy behind a generic route name. Adding an ordinary championship source must reuse the same control and evidence semantics. An identity, a configured route or a safety limit can differ. A new business object requires explicit domain review. Preserve existing LNV and IGN behavior without manufacturing extra implementation paths to demonstrate reuse.

## Runtime and bounded transport

Use Spring scheduling for ordinary and explicitly admitted collection and Apache HttpClient for bounded transport. Use jsoup for complete HTML documents and Commons CSV for supported exports. An incomplete or oversized response is a failed observation. Retain native connection pools for all providers and native retries where the provider allows them.

Reuse the existing Apache client's route configuration independently for FFVB, LNV and IGN. Gluetun can serve multiple clients. Process-wide settings would couple sports sources to geocoding and internal clients. A failed HTTPS tunnel can return an HTTP status before the origin exchange begins. Use the connection and transport stages to distinguish these failures while keeping the logical read outcome.

### FFVB request starts

Keep operator settings in [Spring Boot configuration properties](https://docs.spring.io/spring-boot/4.1/reference/features/external-config.html). The existing [Resilience4j rate limiter](https://resilience4j.readme.io/docs/ratelimiter) replenishes a fixed cycle. Adjacent cycles can allow more starts than a rolling minute, and changing a limit does not re-order waiting callers. Keep the existing limiter for LNV and IGN. FFVB uses one transfer at a time and at least 14 seconds between physical starts. This conservative pilot setting does not establish sustainable throughput. More waiting threads, a peak override or saved credits cannot demonstrate additional safe capacity.

Register the FFVB [Apache response interceptor](<https://hc.apache.org/httpcomponents-client-5.6.x/current/httpclient5/apidocs/org/apache/hc/client5/http/impl/classic/HttpClientBuilder.html#addResponseInterceptorFirst(org.apache.hc.core5.http.HttpResponseInterceptor)>) before decoding. A refused response can carry an unreadable entity, in which case waiting for the retry callback would lose the shared pause. Keep the [native retry strategy](https://hc.apache.org/httpcomponents-client-5.6.x/current/httpclient5/apidocs/org/apache/hc/client5/http/impl/DefaultHttpRequestRetryStrategy.html) for LNV and IGN. Return each FFVB response before following a redirect or retrying. An inactivity timeout alone cannot bound the duration of a slow body. Verify that cancellation releases the transfer.

A reservation and outcome in F01 span the gap between database authority and HTTP. Neither an in-memory limiter nor a season-level pause survives all relevant failures. One durable provider state covers even directory reads outside cycles. Database and HTTP commits are independent, so unresolved reservations can require authorized intervention. A process restart cannot resolve uncertainty or shorten a known wait. See [FFVB continuity and recovery](plan.md#ffvb-continuity-and-recovery).

## FFVB source patterns

Seasonal context and qualified published groups identify calendar scopes. A shared response may cover more than one eligible pool without granting authority to apply ineligible rows. Interpret ranks and special results only when the qualified source supplies them. A provider observation covers only the fixture or sample inspected.

A complete HTML page may supply a calendar and an official table. Other pages need a scoped CSV for participant identity. A mandatory export would delay autonomous totals and spend a second start. The existing F02 order allows one calendar envelope per pool and read. Keep reliable neighbors of an unresolved row together in that envelope, even if they must wait for an indispensable export. Other authorized pools and independently qualified HTML tables can progress. Optional points alone cannot delay a new total.

A familiar URL or matching label cannot prove identical coverage. Verify contextual row membership and standings separately before relying on sharing. A skipped comparison provides no evidence of a change. A conflicting nonempty version requires confirmation before handoff. Once a complete calendar is accepted F02 can apply absence immediately. Counting every plausible fixture row, including ordinary cells of explicit width one, protects that decision without a second inventory or systematic double read.

A fast need can overtake delayed hourly monitoring while a page waits. Freezing one priority at admission loses that crossover. Carry deadline and period for each relevant reason until the next physical start. [FR-037](spec.md#cadence-and-controls) compares current relative delay and reserves every fifth start for the oldest ready background need when one exists. Exports, redirects and menu traversal return to the same decision. A hidden continuation would bypass both fairness and provider restrictions.

### FFVB fast checks during a routine overrun

Freezing a second list blocks newly due confirmations whenever both lists remain busy. A third list would repeat the problem. Keep the primary set finite for whole-control proof, update its waiting roles in place and grant additional winning groups incrementally to one follow-up. Reserving one physical response can satisfy roles in both cycles. Keep separate ownership and observation order. One successful follow-up cannot establish whole-control coverage.

Compute demand in the collector from a complete read-only set of eligible facts. Grant and record only the selected exchange. Measure projection size, SQL work and impact on other providers before considering an index or cache. An uncertain sporting write remains unconfirmed. Re-evaluate accepted facts on the next permissible read without retaining or replaying the observation body.

### FFVB capacity and freshness

At 14 seconds between starts the earliest start of request `r` is `(r − 1) × 14 s` from an immediate first start. At most 22 requests can start within five minutes. For 100 simultaneous changes on 25 equal pages at most 88 can even start in that interval with self-contained HTML. An indispensable export per page doubles 25 or 100 page requests to 50 or 200 starts. Separate tables, discovery, retries and slow responses further constrain service. These are ideal bounds, independent of how fast F02 accepts an observation.

Use [SC-011](spec.md#measurable-outcomes) as a measured goal. Under the pilot limit even the favorable burst cannot guarantee it. Compare equal coverage, preserve unobserved intervals and measure scores and tables from their own availability. A single observed value or a short integration time cannot establish end-to-end freshness.

## LNV coverage, time and images

Use qualified seasonal championship and phase context, with explicit roster associations when available. Resolve dates and offset-sensitive displays using their supported source semantics. Keep document uncertainty separate from accepted match and result facts. Present the provider's useful team logo through the F02 ownership boundary.

## Club geocoding

Use public IGN Géoplateforme for the permitted effective address and a municipality fallback. F02 owns locality input and freshness. A unique useful result can update the current locality. An ambiguous or stale result preserves existing accepted information.

## Current state, restart and manual operations

Current authority and inputs determine admission, interruption and exact-scope retry. Keep an unconfirmed response distinct from a failed or committed operation. The collector's normal lifecycle and the qualified scope determine recovery. Use the existing owner and result views for useful, non-sensitive evidence.

## Admission persistence

Use the existing application transaction and PostgreSQL ordering for admitted targets and observation evidence. Preserve identity, scope, current eligibility and the retained successful attempt.

## Historical logo evidence

Historical observations can inform recovery of an eligible image reference. Verify current identity, provenance and authorized read access through F02 and [the transition owner](../014-v1-v2-transition/spec.md).
