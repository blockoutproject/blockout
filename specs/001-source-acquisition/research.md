# Research: acquisition and source operations

## Scope and evidence

[F01](spec.md) owns acquisition behavior. [F02](../002-sporting-data/plan.md) owns sporting integration and [F12](../013-administration-app-configuration/plan.md) owns authorization. Supplier samples inform supported formats. Keep raw samples and live qualification records in the authorized operating documentation.

## Runtime and bounded transport

Use Spring scheduling for ordinary and explicitly admitted collection and Apache HttpClient for bounded transport. Use jsoup for complete HTML documents and Commons CSV for supported exports. An incomplete or oversized response is a failed observation. Native HTTP retry and connection-pool support keep transport behavior in its owning library.

Reuse the existing Apache client's route configuration independently for FFVB, LNV and IGN. Gluetun can serve multiple clients. Process-wide settings would couple sports sources to geocoding and internal clients. A failed HTTPS tunnel can return an HTTP status before the origin exchange begins. Use the connection and transport stages to distinguish these failures while keeping the logical read outcome.

### FFVB request starts

Keep operator settings in [Spring Boot configuration properties](https://docs.spring.io/spring-boot/4.1/reference/features/external-config.html). The existing [Resilience4j rate limiter](https://resilience4j.readme.io/docs/ratelimiter) replenishes a fixed cycle. Adjacent cycles can allow more starts than a rolling minute, and changing a limit does not re-order waiting callers. Keep the existing limiter for LNV and IGN. FFVB needs one admission decision that accounts for pending connections, active scores, the rolling window and a provider pause. Separate that timing calculation from the waiting readers. No polling job, persistent queue or additional retry loop is needed.

Register the FFVB [Apache response interceptor](<https://hc.apache.org/httpcomponents-client-5.6.x/current/httpclient5/apidocs/org/apache/hc/client5/http/impl/classic/HttpClientBuilder.html#addResponseInterceptorFirst(org.apache.hc.core5.http.HttpResponseInterceptor)>) before decoding. A refused response can carry an unreadable entity, in which case waiting for the retry callback would lose the shared pause. Retain the [native retry strategy](https://hc.apache.org/httpcomponents-client-5.6.x/current/httpclient5/apidocs/org/apache/hc/client5/http/impl/DefaultHttpRequestRetryStrategy.html) for retryable methods, counts and delay parsing.

## FFVB source patterns

Seasonal context and qualified published groups identify calendar scopes. A shared response may cover more than one eligible pool without granting authority to apply ineligible rows. Interpret ranks and special results only when the qualified source supplies them. A provider observation covers only the fixture or sample inspected.

A complete HTML calendar can provide results and official standings in one read. A mandatory export adds latency and consumes capacity even when all facts are already verified. HTML alone can lack both club codes. Check the current evidence and request the exact scoped CSV whenever identity or coverage depends on it. Do not substitute stored labels or generalize an export observed for one organizer to another.

Keep selection and timing with the provider that understands the source. A fixed sequence of fast requests can starve discovery, while the oldest deadline alone ignores the different polling intervals. [FR-037](spec.md#cadence-and-controls) compares delay relative to each interval and reserves a turn for waiting background reads. This orders work within a fixed budget. It cannot create capacity. Validate the trade-off at equal coverage before drawing conclusions about freshness.

### FFVB fast checks during a routine overrun

An eligible publication follow-up can use spare capacity while its admitted primary passage continues. Keep publication facts, controls and observed transport behavior distinct.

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
