package com.blockout.backend.testsupport;

import com.blockout.backend.collection.application.model.CollectionExchange.Page;
import com.blockout.backend.collection.application.model.CollectionExchange.Role;
import com.blockout.backend.collection.application.model.CollectionState.StartCycle;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.service.CollectionFacts;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Synthetic inputs for tests of admission, sporting writes and operator controls. */
public final class CollectionSelectionFixture {
  private CollectionSelectionFixture() {}

  /** Select every eligible role, independently of any provider timing or ranking. */
  public static StartCycle select(
      CollectionFacts facts, UUID cycle, UUID startup, UUID control, long revision) {
    List<Role> roles = new ArrayList<>();
    UUID cursor = null;
    do {
      Page page =
          facts.page(
              startup,
              control,
              revision,
              cursor,
              Instant.EPOCH,
              Instant.EPOCH,
              Instant.EPOCH,
              Instant.EPOCH);
      page.items()
          .forEach(
              item -> {
                Target target = item.target();
                roles.add(
                    new Role(
                        target.scopeId(),
                        target.kind(),
                        target.sourceBindingId(),
                        target.url(),
                        false));
              });
      cursor = page.nextAfterId();
    } while (cursor != null);
    return new StartCycle(cycle, startup, control, null, revision, null, roles);
  }

  /** Build a well-formed proposal even in tests where closure prevents another facts read. */
  public static List<Role> discovery(JdbcTemplate sql, UUID source) {
    String reference =
        sql.queryForObject(
            "SELECT accepted_url FROM collection_source_binding WHERE id=?", String.class, source);
    return List.of(new Role(source, CollectionTargetKindEnum.DISCOVERY, source, reference, false));
  }

  /**
   * Supply only the selected grant under test. Exchange authorization has its own integration
   * suite.
   */
  public static void startRead(
      JdbcTemplate sql,
      UUID cycle,
      UUID scope,
      CollectionTargetKindEnum kind,
      long ordinal,
      Instant departure) {
    int selected =
        sql.update(
            "UPDATE collection_target SET reservation_id=?, read_ordinal=?, started_at=? WHERE cycle_id=? AND scope_id=? AND kind=?",
            UUID.randomUUID(),
            ordinal,
            Timestamp.from(departure),
            cycle,
            scope,
            kind.name());
    if (selected != 1) {
      throw new IllegalStateException("Expected one selected role");
    }
  }

  /**
   * Model transport-independent evidence for tests that replay arbitrary observation orders. Only a
   * synthetic cycle with no issued read may use this fixture.
   */
  public static void withoutTransport(JdbcTemplate sql, UUID cycle) {
    int prepared =
        sql.update(
            """
        UPDATE collection_cycle SET requires_grant = FALSE WHERE id = ?
        AND NOT EXISTS (SELECT 1 FROM collection_target WHERE cycle_id = ?
            AND (reservation_id IS NOT NULL OR read_ordinal IS NOT NULL))
        """,
            cycle,
            cycle);
    if (prepared != 1) {
      throw new IllegalStateException("Expected a synthetic cycle without any read");
    }
  }

  /** Sporting-only scenarios use an explicit request with no implicit provider planner. */
  public static UUID manual(JdbcTemplate sql, UUID control) {
    UUID request = UUID.randomUUID();
    sql.update(
        "UPDATE collection_control SET request_id=?, requested_mode='MANUAL' WHERE id=?",
        request,
        control);
    return request;
  }
}
