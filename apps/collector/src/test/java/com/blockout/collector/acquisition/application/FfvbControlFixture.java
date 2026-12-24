package com.blockout.collector.acquisition.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.blockout.collector.acquisition.application.CollectionBackend.Access;
import com.blockout.collector.acquisition.application.CollectionBackend.ControlWork;
import com.blockout.collector.acquisition.application.CollectionBackend.Fact;
import com.blockout.collector.acquisition.application.CollectionBackend.Facts;
import com.blockout.collector.acquisition.application.CollectionBackend.Grant;
import com.blockout.collector.acquisition.application.CollectionBackend.ReportExchange;
import com.blockout.collector.acquisition.application.CollectionBackend.Reservation;
import com.blockout.collector.acquisition.application.CollectionBackend.ReserveExchange;
import com.blockout.collector.acquisition.application.CollectionBackend.Role;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.CollectorLifecycle.AdmittedCycle;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.collector.generated.ingestion.model.ExchangeOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.ExchangePurposeEnum;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/** Real F01 selection and exchange rights for synthetic HTTP fixtures. */
record FfvbControlFixture(CollectionBackend backend, CollectorLifecycle lifecycle) {
  /** Distinct roles on the same response share the backend-issued observation order. */
  record Read(AdmittedCycle cycle, List<Grant> grants, CollectorLifecycle lifecycle) {
    long ordinal(Target target) {
      return grant(target.scopeId(), target.kind()).readOrdinal();
    }

    SportingObservation.Context context(
        UUID scope, CollectionTargetKindEnum role, Instant observedAt) {
      return context(scope, role, observedAt, null);
    }

    SportingObservation.Context context(
        UUID scope, CollectionTargetKindEnum role, Instant observedAt, Instant publishedAt) {
      Grant grant = grant(scope, role);
      return new SportingObservation.Context(
          grant.cycleId(), grant.readOrdinal(), observedAt, publishedAt);
    }

    private Grant grant(UUID scope, CollectionTargetKindEnum role) {
      return grants.stream()
          .filter(grant -> grant.target().scopeId().equals(scope) && grant.target().kind() == role)
          .findFirst()
          .orElseThrow();
    }

    void finish() {
      lifecycle.complete(cycle, Instant.now());
    }
  }

  /** Select one physical page under its current revision. Never manufacture a target reference. */
  Read read(UUID controlId, Predicate<Target> selected) {
    ControlWork control = current(controlId);
    List<Role> roles = roles(control, selected);
    AdmittedCycle cycle = lifecycle.admit(controlId, null, control.revision(), null, roles);
    return grant(cycle, roles);
  }

  /** Explicit requests retain their exact backend-selected snapshot. */
  Read read(AdmittedCycle cycle, Predicate<Target> selected) {
    List<Role> roles = snapshot(cycle).stream().filter(selected).map(this::required).toList();
    return grant(cycle, roles);
  }

  private Read grant(AdmittedCycle cycle, List<Role> roles) {
    UUID control = cycle.getCycle().controlId();
    Reservation exchange =
        publication(control, current(control).revision(), roles, ExchangeOutcomeEnum.VALID);
    assertThat(exchange.grants())
        .hasSize(roles.size())
        .allSatisfy(grant -> assertThat(grant.cycleId()).isEqualTo(cycle.getCycle().id()));
    return new Read(cycle, exchange.grants(), lifecycle);
  }

  private ControlWork current(UUID control) {
    return lifecycle.work().controls().stream()
        .filter(work -> work.id().equals(control))
        .findFirst()
        .orElseThrow();
  }

  private List<Target> snapshot(AdmittedCycle cycle) {
    CollectionBackend.TargetPage page = backend.targets(cycle.activeId(), 0);
    assertThat(page.hasNext()).isFalse();
    return page.items();
  }

  List<Role> calendar(ControlWork control, UUID pool) {
    return roles(
        control,
        row -> row.kind() == CollectionTargetKindEnum.CALENDAR && pool.equals(row.scopeId()));
  }

  private List<Role> roles(ControlWork control, Predicate<Target> selected) {
    Instant now = Instant.now();
    Facts page =
        backend.facts(
            lifecycle.getIncarnationId(),
            control.id(),
            control.revision(),
            now,
            now,
            now.minusSeconds(900),
            now.minusSeconds(300),
            null);
    assertThat(page.nextAfterId()).isNull();
    List<Role> roles =
        page.items().stream().map(Fact::target).filter(selected).map(this::required).toList();
    assertThat(roles).isNotEmpty();
    return roles;
  }

  AdmittedCycle admitCalendar(ControlWork control, UUID pool) {
    AdmittedCycle cycle =
        lifecycle.admit(control.id(), null, control.revision(), null, calendar(control, pool));
    authorize(cycle);
    return cycle;
  }

  /** Match the synthetic passage's catalogue-before-calendar order to actual backend grants. */
  void authorize(AdmittedCycle cycle) {
    UUID id = cycle.getCycle().id();
    UUID incarnation = lifecycle.getIncarnationId();
    if (cycle.getCycle().sourceBindingId() != null) {
      exchange(
          new ReserveExchange(
              incarnation,
              CollectionProviderEnum.FFVB,
              ExchangePurposeEnum.VALIDATION,
              null,
              null,
              null,
              id,
              null,
              null),
          ExchangeOutcomeEnum.VALID);
      return;
    }
    UUID control = cycle.getCycle().controlId();
    long revision = current(control).revision();
    long ordinal = 0;
    for (Target target :
        snapshot(cycle).stream()
            .sorted(Comparator.comparing(row -> row.kind() != CollectionTargetKindEnum.DISCOVERY))
            .toList()) {
      // The fixture supplies no catalogue content, only the calendar is a successful response.
      ExchangeOutcomeEnum outcome =
          target.kind() == CollectionTargetKindEnum.DISCOVERY
              ? ExchangeOutcomeEnum.INCONCLUSIVE
              : ExchangeOutcomeEnum.VALID;
      Reservation reservation = publication(control, revision, List.of(required(target)), outcome);
      assertThat(reservation.grants()).hasSize(1);
      Grant grant = reservation.grants().getFirst();
      assertThat(grant.cycleId()).isEqualTo(id);
      ordinal++;
      assertThat(grant.readOrdinal()).isEqualTo(ordinal);
    }
  }

  private Role required(Target target) {
    String reference = target.url() == null ? null : target.url().toString();
    return new Role(target.scopeId(), target.kind(), target.sourceBindingId(), reference, false);
  }

  private Reservation publication(
      UUID control, long revision, List<Role> roles, ExchangeOutcomeEnum outcome) {
    return exchange(
        new ReserveExchange(
            lifecycle.getIncarnationId(),
            CollectionProviderEnum.FFVB,
            ExchangePurposeEnum.PUBLICATION,
            control,
            revision,
            null,
            null,
            null,
            roles),
        outcome);
  }

  private Reservation exchange(ReserveExchange request, ExchangeOutcomeEnum outcome) {
    Access access = backend.access(lifecycle.getIncarnationId(), CollectionProviderEnum.FFVB);
    assertThat(access.minimumSpacingMillis()).isEqualTo(14_000L);
    assertThat(access.hold()).isNull();
    assertThat(access.reserved()).isFalse();
    Instant earliest = access.nextStart();
    Instant now = Instant.now();
    if (earliest != null && earliest.isAfter(now)) {
      Duration remaining = Duration.between(now, earliest);
      await()
          .pollDelay(remaining)
          .atMost(remaining.plusSeconds(1))
          .until(() -> !Instant.now().isBefore(earliest));
    }
    Reservation reservation = backend.reserve(request);
    backend.report(
        new ReportExchange(
            lifecycle.getIncarnationId(),
            CollectionProviderEnum.FFVB,
            reservation.reservationId(),
            outcome,
            Instant.now(),
            null,
            null,
            false,
            List.of(),
            null));
    return reservation;
  }
}
