package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.SportingObservation.Calendar;
import com.blockout.collector.acquisition.application.SportingObservation.Failure;
import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.commons.csv.DuplicateHeaderMode;
import org.jspecify.annotations.Nullable;

/** Supplement for one complete HTML selection. Jo and Match alone cannot identify a pool. */
final class FfvbExport {
  private static final List<String> HEADER =
      List.of(
          "Entité", "Jo", "Match", "Date", "Heure", "EQA_no", "EQA_nom", "EQB_no", "EQB_nom", "Set",
          "Score", "Total", "Salle", "Arb1", "Arb2", "");
  private static final CSVFormat FORMAT =
      CSVFormat.DEFAULT
          .builder()
          .setDelimiter(';')
          .setHeader()
          .setAllowMissingColumnNames(true)
          .setDuplicateHeaderMode(DuplicateHeaderMode.DISALLOW)
          .get();

  private final Map<String, Optional<CSVRecord>> rows = new LinkedHashMap<>();
  private final List<Failure> unattributed = new ArrayList<>();

  private FfvbExport() {}

  static FfvbExport read(byte[] csv, String organizer, Set<String> references) {
    FfvbExport export = new FfvbExport();
    try (CSVParser parser = FORMAT.parse(new StringReader(new String(csv, FfvbPage.CHARSET)))) {
      if (!HEADER.equals(parser.getHeaderNames())) {
        throw new FfvbAcquisitionException("Unsupported FFVB results columns");
      }
      for (CSVRecord row : parser) {
        if (row.size() < 3 || !organizer.equals(row.get("Entité"))) {
          throw new FfvbAcquisitionException("Unattributable FFVB export row");
        }
        String reference = row.get("Match").strip();
        if (reference.isBlank() || !references.contains(reference)) {
          export.unattributed.add(
              FfvbFacts.failure(
                  reference.isBlank() ? "row" : reference, "unqualified-match-context"));
          continue;
        }
        if (!row.isConsistent() || !row.get(HEADER.size() - 1).isEmpty()) {
          export.rows.put(reference, Optional.empty());
        } else {
          // A rejected reference stays rejected even if a later row repeats one version.
          export.rows.merge(
              reference,
              Optional.of(row),
              (first, next) ->
                  first.filter(previous -> Arrays.equals(previous.values(), row.values())));
        }
      }
      return export;
    } catch (IOException | UncheckedIOException | IllegalArgumentException invalid) {
      throw new FfvbAcquisitionException("Unreadable FFVB results export");
    }
  }

  /** A well-formed file can still lack every usable row for one pool. */
  boolean contributesTo(Calendar calendar) {
    return calendar.matches().stream().anyMatch(match -> row(match.nativeMatchReference()) != null);
  }

  List<Failure> unattributed() {
    return unattributed;
  }

  /** A malformed or conflicting row still names its match. */
  boolean hasReference(String reference) {
    return rows.containsKey(reference);
  }

  @Nullable CSVRecord row(String reference) {
    return rows.getOrDefault(reference, Optional.empty()).orElse(null);
  }
}
