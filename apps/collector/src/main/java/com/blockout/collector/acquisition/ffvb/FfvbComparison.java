package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionBackend.Publication;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.SportingObservation.CalendarTooLargeException;
import com.blockout.collector.acquisition.application.SportingObservation.Standing;
import com.blockout.collector.acquisition.application.SportingObservation.Standings;
import com.blockout.collector.acquisition.ffvb.FfvbCalendar.Fixtures;
import com.blockout.collector.acquisition.ffvb.FfvbFacts.Row;
import java.net.URI;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** A single comparison opportunity per role, detached from an admitted shared page. */
record FfvbComparison(
    URI individual, URI shared, @Nullable Fixtures fixtures, @Nullable Standings table) {
  @Nullable Publication compare(Target target, Standings observed) {
    if (table == null || observed.rows().isEmpty()) {
      return null;
    }
    if (!table.columns().equals(observed.columns())
        || table.rows().size() != observed.rows().size()) {
      return decision(target, false);
    }
    for (int i = 0; i < table.rows().size(); i++) {
      Standing a = table.rows().get(i);
      Standing b = observed.rows().get(i);
      if (!a.sourceName().equals(b.sourceName())
          || a.position() != null && b.position() != null && !a.position().equals(b.position())
          || a.statistics().entrySet().stream()
              .anyMatch(
                  cell ->
                      b.statistics().containsKey(cell.getKey())
                          && !cell.getValue().equals(b.statistics().get(cell.getKey())))) {
        return decision(target, false);
      }
    }
    return decision(target, true);
  }

  @Nullable Publication compare(
      Target target, Fixtures observed, @Nullable FfvbExport export, boolean successful) {
    if (fixtures == null) {
      return null;
    }
    Map<String, Row> current =
        observed.rows().stream().collect(Collectors.toMap(Row::reference, Function.identity()));
    boolean sameReferences = fixtures.rows().size() == current.size();
    for (Row row : fixtures.rows()) {
      Row other = current.get(row.reference());
      if (other == null) {
        sameReferences = false;
        continue;
      }
      if (row.facts() == null || other.facts() == null) {
        continue;
      }
      if (!row.matchday().equals(other.matchday())
          || !row.facts().compatible(other.facts())
          || export != null && !row.compatible(other, export)) {
        return decision(target, false);
      }
    }
    if (fixtures.incompleteStructure() || observed.incompleteStructure()) {
      return null;
    }
    if (!sameReferences) {
      return decision(target, false);
    }
    // A matching form permits an export but cannot establish a missing club association.
    try {
      return successful && fixtures.calendar(null).acquisitionSuccessful()
          ? decision(target, true)
          : null;
    } catch (CalendarTooLargeException oversized) {
      // Only the alternative exceeded the envelope limit after accounting for its failures.
      return null;
    }
  }

  private Publication decision(Target target, boolean equal) {
    return new Publication(target.poolId(), individual, shared, equal, equal ? null : Boolean.TRUE);
  }
}
