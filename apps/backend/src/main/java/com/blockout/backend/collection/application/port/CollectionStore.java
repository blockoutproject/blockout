package com.blockout.backend.collection.application.port;

import com.blockout.backend.collection.application.model.CollectionAttempt;
import com.blockout.backend.collection.application.model.CollectionResult;
import com.blockout.backend.collection.application.model.CollectionState;
import com.blockout.backend.collection.application.model.CollectionState.Candidate;
import com.blockout.backend.collection.application.model.CollectionState.Control;
import com.blockout.backend.collection.application.model.CollectionState.ControlScope;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.Runtime;
import com.blockout.backend.collection.application.model.CollectionState.Source;
import com.blockout.backend.collection.application.model.CollectionState.StartCycle;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.model.InitialCoverage;
import com.blockout.backend.collection.application.model.RecordCollectionResult;
import com.blockout.backend.generated.ingestion.model.CollectionInterruptionReasonEnum;
import com.blockout.backend.generated.ingestion.model.CollectionModeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionStageEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Current-state persistence operations; callers own transactions and runtime-first lock ordering.
 */
public interface CollectionStore {
  /**
   * Retains backend-authorized initial intent under the locked season/control.
   *
   * @param id existing or newly prepared control
   * @param requestId single pending identity
   * @param sourceIds exact selected roots
   * @param scopeIds narrower failed scopes, or empty for the roots
   * @return persisted current control, preserving its ordinary activity
   */
  Control setInitialIntent(UUID id, UUID requestId, Set<UUID> sourceIds, Set<UUID> scopeIds);

  /**
   * Locks the existing family or establishes it for its first ordinary or historical use.
   *
   * @param seasonId already locked canonical season
   * @param provider selected authority
   * @param enabledOnCreate initial ordinary activity, applied only when creating a control
   * @return existing or newly created locked control
   */
  Control ensureSeasonControl(
      UUID seasonId, CollectionProviderEnum provider, boolean enabledOnCreate);

  /**
   * Pages current initial evidence independently of operational results.
   *
   * @param seasonId canonical season
   * @param page zero-based page
   * @param size bounded page size
   * @return current report without a total-count query
   */
  InitialCoverage.Page initialCoverage(UUID seasonId, int page, int size);

  /**
   * Reads only existing requested scopes for narrower retry validation.
   *
   * @param sourceIds exact roots
   * @param scopeIds exact narrower selection
   * @return current rows, with no fabricated result for missing scopes
   */
  List<InitialCoverage> initialCoverage(Set<UUID> sourceIds, Set<UUID> scopeIds);

  /**
   * Reads a single current initial key under the caller's runtime/season/cycle locks.
   *
   * @param sourceId binding owner
   * @param scopeId stable target
   * @param stage acquisition role
   * @param phase acquisition or integration
   * @return retained current initial evidence, if explicitly requested
   */
  Optional<InitialCoverage> initialCoverage(
      UUID sourceId, UUID scopeId, CollectionStageEnum stage, CollectionPhaseEnum phase);

  /**
   * Replaces one explicitly selected current initial row; ordinary results never call this write.
   *
   * @param coverage requested or attributable evidence under its owner locks
   */
  void saveInitialCoverage(InitialCoverage coverage);

  /**
   * Marks still-unconfirmed selected work unavailable at terminal completion.
   *
   * @param cycleId exact completed initial passage
   */
  void finishInitialCoverage(UUID cycleId);

  /**
   * Reads actual attempt evidence for a bounded selection.
   *
   * @param controlId independent acquisition family
   * @param scopeIds bounded selection batch
   * @return actual current acquisition evidence, never admission timestamps
   */
  List<CollectionAttempt> attempts(UUID controlId, List<UUID> scopeIds);

  /**
   * Reads the environment registration.
   *
   * @return current registration without claiming or changing work
   */
  Runtime runtime();

  /**
   * Holds the shared runtime fence through caller commit.
   *
   * @return registration held under a shared lock through the caller transaction
   */
  Runtime lockRuntime();

  /**
   * Excludes admitted writes while replacing the runtime.
   *
   * @return registration held under an exclusive lock through the caller transaction
   */
  Runtime lockRuntimeForReplacement();

  /**
   * Replaces the exclusively locked startup identity.
   *
   * @param incarnationId new startup; caller already holds the exclusive runtime lock
   * @return flushed native collector revision
   */
  Runtime replaceRuntime(UUID incarnationId);

  /**
   * Resolves the season before loading mutable control state.
   *
   * @param id known control
   * @return canonical season or null for a seasonless family, without loading managed state
   */
  default UUID controlSeason(UUID id) {
    return controlScope(id).seasonId();
  }

  /**
   * Reads immutable control ownership without loading mutable control state.
   *
   * @param id known control
   * @return canonical season (null for a seasonless family) and collection family
   */
  ControlScope controlScope(UUID id);

  /**
   * Resolves the season before loading mutable candidate state.
   *
   * @param id known candidate
   * @return immutable canonical season before reading mutable candidate state
   */
  UUID sourceSeason(UUID id);

  /**
   * Resolves immutable cycle owners before locking.
   *
   * @param id known current cycle
   * @return immutable owner references before acquiring locks
   */
  CollectionState.CycleScope cycleScope(UUID id);

  /**
   * Holds cycle completion stable through caller commit.
   *
   * @param id current cycle after the runtime fence and any required season lock
   * @return context held under a shared cycle lock until caller commit
   */
  CollectionState.Cycle lockCycle(UUID id);

  /**
   * Reads current control configuration.
   *
   * @param id known control identity
   * @return current control, without locking
   */
  Optional<Control> control(UUID id);

  /**
   * Locks the control after its season.
   *
   * @param id control whose season is already locked, if seasonal
   * @return locked control through commit
   */
  Control lockControl(UUID id);

  /** Locks the control before its cycle without reading pending selections. */
  void lockControlRow(UUID id);

  /**
   * Changes authorized activity and pending intent under the already locked control.
   *
   * @param id locked control
   * @param enabled desired activity
   * @param requestId single pending intent, or null to cancel it
   * @param mode manual mode for new intent, or null when cancelled
   * @return flushed current control; unchanged values do not advance the revision
   */
  Control setControlIntent(UUID id, boolean enabled, UUID requestId, CollectionModeEnum mode);

  /**
   * Lists current control configuration.
   *
   * @return complete current configuration list in identity order
   */
  List<Control> controls();

  /**
   * Lists only controls belonging to the requested operator scope.
   *
   * @param seasonId selected season, or null for seasonless controls
   * @return scoped configuration in identity order, also used for deterministic control locking
   */
  List<Control> controls(UUID seasonId);

  /**
   * Reads the current supported source.
   *
   * @param id supported source identity
   * @return current binding without locking
   */
  Optional<Source> source(UUID id);

  /**
   * Finds the existing root without loading other source configurations.
   *
   * @param seasonId locked canonical season
   * @param provider designated authority
   * @param organizerReference exact native organizer or championship identity
   * @return the unique current binding for that season/provider/root, if present
   */
  Optional<Source> source(
      UUID seasonId, CollectionProviderEnum provider, String organizerReference);

  /** Reads the locked reference and its presentation without caching a mutable binding. */
  Optional<CollectionState.LaunchedSource> launchedSource(
      UUID seasonId, CollectionProviderEnum provider, String organizerReference);

  /**
   * Locks the candidate after its season.
   *
   * @param id candidate whose canonical season is already locked
   * @return locked current candidate
   */
  Source lockSource(UUID id);

  /**
   * Lists current sources within the locked season.
   *
   * @param seasonId locked canonical season
   * @return current source configuration ordered by provider, organizer and identity
   */
  List<Source> sources(UUID seasonId);

  /** Lists the provider roots eligible for ordinary catalogue collection in stable source order. */
  List<Source> ordinarySources(UUID seasonId, CollectionProviderEnum provider);

  /**
   * Locks the accepted reference on its first initial use without admitting it to ordinary
   * discovery.
   *
   * @param source qualified selected source in the locked season
   * @return locked source with its accepted URL and flushed revision
   */
  Source lockAcceptedSource(CollectionState.Source source);

  /**
   * Creates an unqualified candidate under the owning season lock.
   *
   * @param seasonId canonical open season
   * @param provider designated authority
   * @param organizerReference expected native identity, unique within this season/provider
   * @param candidateUrl syntactically valid proposed URL
   * @return persisted unqualified source
   */
  Source createSource(
      UUID seasonId,
      CollectionProviderEnum provider,
      String organizerReference,
      String candidateUrl);

  /**
   * Persists one approved state change and advances its native collector revision.
   *
   * @param source new mutable state of the locked source
   * @return flushed current state, including a new revision when renewing obsolete intent
   */
  Source saveSource(Source source);

  /** Checks whether ordinary discovery is already established for the selected provider. */
  boolean hasOrdinarySources(UUID seasonId, CollectionProviderEnum provider);

  /**
   * Lists only validation requests not yet admitted.
   *
   * @return pending candidates with no admitted cycle, ordered by identity
   */
  List<Source> pendingValidations();

  /**
   * Projects exact active validation identities independently of pending intent.
   *
   * @param incarnationId current runtime held by the work read
   * @return running validation cycle IDs
   */
  List<UUID> runningValidationCycleIds(UUID incarnationId);

  /**
   * Reads retained current context without a history guarantee.
   *
   * @param id cycle identity
   * @return retained current context, never a guarantee of historical lookup
   */
  Optional<Cycle> cycle(UUID id);

  /**
   * Reads selected retained contexts against the same current runtime incarnation.
   *
   * @param ids cycle identities needed by one configuration list; empty selects nothing
   * @return retained contexts keyed by identity; concurrently discarded contexts are absent
   */
  Map<UUID, Cycle> cycles(List<UUID> ids);

  /**
   * Persists the purpose and allocates a native monotonic order.
   *
   * @param command validated admission identity/context
   * @param mode backend-selected collection mode, null for validation
   * @param candidate exact validation snapshot, null for control
   * @param now logical start timestamp
   * @return persisted current cycle with a database-allocated order
   */
  Cycle createCycle(StartCycle command, CollectionModeEnum mode, Candidate candidate, Instant now);

  /**
   * Consumes pending intent and publishes the admitted context atomically.
   *
   * @param control locked current owner
   * @param cycle newly admitted cycle
   */
  void startControl(Control control, Cycle cycle);

  /**
   * Publishes the admitted publication follow-up alongside the primary.
   *
   * @param control locked current competition owner
   * @param cycle new follow-up
   */
  void startFastControl(Control control, Cycle cycle);

  /**
   * Links the exact candidate without changing its collector revision.
   *
   * @param source locked candidate
   * @param cycle newly admitted validation
   */
  void startValidation(Source source, Cycle cycle);

  /**
   * Removes obsolete context and snapshots without changing accepted facts.
   *
   * @param id previous owner cycle, never the newly admitted cycle
   */
  void discardCycle(UUID id);

  /**
   * Persists one bounded batch of immutable references.
   *
   * @param cycleId newly admitted cycle
   * @param targets one bounded batch of immutable authorized references
   */
  void addTargets(UUID cycleId, List<Target> targets);

  /**
   * Pages the snapshot without a total-count query.
   *
   * @param cycleId current admitted cycle
   * @param page zero-based native page
   * @param size bounded request size
   * @return a native bounded slice in stable kind/scope order
   */
  CollectionState.SnapshotPage targets(UUID cycleId, int page, int size);

  /**
   * Identifies unfinished primary roles, including conditional tables with their calendar.
   *
   * @param kinds roles whose release depends on completion evidence
   * @param cycle running primary under the current season and control locks
   * @return unfinished frozen roles without terminal evidence from this or a later cycle
   */
  List<CollectionState.UnfinishedPublicationTarget> unfinishedPublicationTargets(
      Cycle cycle, Set<CollectionTargetKindEnum> kinds);

  /** Current target state under the same runtime and control fence as admission. */
  List<CollectionState.FfvbRole> ffvbRoles(UUID cycleId);

  List<CollectionState.FfvbRole> ffvbReservation(UUID reservationId);

  /** Normal completion waits for every required observation, including its pending export. */
  boolean hasRequiredFfvbGrant(UUID cycleId);

  /** Replace the latest grant only, never the existing role identity or initial membership. */
  void saveFfvbGrant(CollectionState.FfvbRole role);

  /** A finished FFVB observation frees the role and preserves its successful page start. */
  void recordFfvbOutcome(Cycle cycle, Target target, RecordCollectionResult command);

  /** Loads current link evidence for the authorized bindings in one read. */
  List<CollectionState.FfvbPublication> ffvbPublications(List<UUID> bindings);

  /** Replaces a single binding's proof under the existing collection control lock. */
  void replaceFfvbPublications(UUID binding, Set<CollectionState.FfvbPublication> proofs);

  /** Reads the frozen pools and exact publication URLs for the primary passage. */
  List<CollectionState.PoolReservation> poolReservations(UUID cycleId);

  /**
   * Resolves one retained parent with the required acquisition role in a bounded query.
   *
   * @param cycleId current context
   * @param scopeIds candidate parent identities; may be empty
   * @param kind required frozen role
   * @return first admitted target in scope UUID order, or empty when no candidate is admitted
   */
  Optional<Target> firstTarget(UUID cycleId, List<UUID> scopeIds, CollectionTargetKindEnum kind);

  /**
   * Serializes result writes with completion after runtime and season fencing.
   *
   * @param id retained context
   * @return exclusively locked cycle
   */
  Cycle lockCycleForUpdate(UUID id);

  /** True only for a locked FFVB validation with proven absence of any previous send. */
  boolean validationUnsent(long cycleOrder);

  void markValidationSent(long cycleOrder);

  /**
   * Reads the previous evidence for exactly one stable key.
   *
   * @param controlId independent control
   * @param scopeId stable resource
   * @param stage acquisition stage
   * @param phase acquisition or integration
   * @return current evidence, if an actual attempt has been recorded
   */
  Optional<CollectionResult> result(
      UUID controlId, UUID scopeId, CollectionStageEnum stage, CollectionPhaseEnum phase);

  /**
   * Replaces one current result under its cycle lock.
   *
   * @param controlId admitted owner
   * @param result newer evidence; unrelated keys remain unchanged
   */
  void saveResult(UUID controlId, CollectionResult result);

  /** Retains a result behind the current projection only for the still-running primary passage. */
  void retainCompletionEvidence(Cycle cycle, RecordCollectionResult result);

  /** Reads current discovery acquisition and integration evidence for exact source identities. */
  List<CollectionResult> catalogResults(UUID seasonId, List<UUID> sourceIds);

  /**
   * Pages matching current evidence and counts the whole control without a historical snapshot.
   *
   * @param controlId independent owner
   * @param filters optional search terms, outcome, source and stage
   * @param page zero-based requested page
   * @param size bounded page size
   * @return latest-first evidence with stable ties, and totals independent of filters or page
   */
  CollectionState.ResultPage results(
      UUID controlId, CollectionState.ResultFilters filters, long page, int size);

  /**
   * Ends an exclusively locked cycle without implying successful collection.
   *
   * @param cycle retained current cycle
   * @param completedAt actual end of selected work
   */
  void complete(Cycle cycle, Instant completedAt);

  /**
   * Records interruption on the exclusively locked cycle.
   *
   * @param cycle exact retained context
   * @param interruptedAt time execution ended
   * @param reason reason execution could not finish
   * @return the interrupted context
   */
  Cycle interrupt(Cycle cycle, Instant interruptedAt, CollectionInterruptionReasonEnum reason);

  /**
   * Reads one exact admitted role in a transaction already holding its runtime fence.
   *
   * @param cycleId current admitted cycle
   * @param scopeId exact target identity
   * @param kind required acquisition role
   * @return frozen target, or empty when that role was not admitted
   */
  Optional<Target> target(UUID cycleId, UUID scopeId, CollectionTargetKindEnum kind);
}
