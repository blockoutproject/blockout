package com.blockout.collector.acquisition.ffvb;

import static com.blockout.collector.acquisition.ffvb.FfvbCalendarFixture.group;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyList;
import static org.mockito.Mockito.anyLong;
import static org.mockito.Mockito.argThat;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.application.CollectionBackend.Grant;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.CollectionBackendFailure;
import com.blockout.collector.acquisition.application.PassageObservations;
import com.blockout.collector.acquisition.application.ProviderException.PermitUnavailable;
import com.blockout.collector.acquisition.application.ProviderObservation;
import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.application.SportingObservation.Calendar;
import com.blockout.collector.acquisition.application.SportingObservation.Standings;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.UncheckedIOException;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.Function;
import org.apache.hc.client5.http.HttpResponseException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

@DisplayName("FFVB admitted publications")
class FfvbPassageTest {
  private static final URI ROOT = URI.create("https://www.ffvbbeach.org/ffvbapp/resu/");
  private static final URI EXPORT = ROOT.resolve("vbspo_calendrier_export.php");
  private static final String FORM = FfvbCalendarFixture.form("TEST", "DIV");
  private static final Instant HTML = Instant.parse("2026-12-20T14:00:00Z");
  private final ProviderHttpClient http = mock(ProviderHttpClient.class);
  private final PassageObservations observations = mock(PassageObservations.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final Clock clock = Clock.fixed(HTML.plusSeconds(5), ZoneOffset.UTC);
  private final FfvbPassage passage = new FfvbPassage(http, clock, meters);

  @Test
  @DisplayName("Only the calendar due for points waits for a shared export")
  void restrictsPointsToTheEligiblePool() {
    // Given
    URI url = publication("TEST");
    String html = FORM + (group("AX", "M1") + group("BX", "M2")).replace("25-20,25-19,25-21", "");
    when(http.page(url)).thenReturn(new ProviderResponse(html.getBytes(FfvbPage.CHARSET), url));
    Target eligible = target(url, "AX");
    Target neighbor = target(url, "BX");
    UUID owner = UUID.randomUUID();

    // When
    Runnable export =
        passage.begin(
            url,
            List.of(
                new Grant(owner, 1, 1, eligible, false), new Grant(owner, 1, 1, neighbor, false)),
            Set.of(eligible.scopeId()),
            ignored -> observations,
            ignored -> {});

    // Then
    assertThat(export).isNotNull();
    verify(observations).submitCalendar(eq(neighbor), eq(1L), any(), any(), any(), isNull());
    verifyNoMoreInteractions(observations);
  }

  @Test
  @DisplayName("An invalid calendar does not count against the table on the same page")
  void separatesStructuralFailures() {
    // Given
    URI url = publication("TEST");
    String html = FORM + FfvbCalendarFixture.marker("AX") + FfvbCalendarFixture.standings();
    when(http.page(url)).thenReturn(new ProviderResponse(html.getBytes(FfvbPage.CHARSET), url));
    Target calendar = target(url, "AX");
    Target table = calendar.toBuilder().kind(CollectionTargetKindEnum.STANDINGS).build();
    UUID owner = UUID.randomUUID();

    // When
    passage.begin(
        url,
        List.of(new Grant(owner, 1, 1, calendar, false), new Grant(owner, 1, 2, table, false)),
        Set.of(),
        ignored -> observations,
        ignored -> {});

    // Then
    assertThat(passage.validStructure(calendar)).isFalse();
    assertThat(passage.validStructure(table)).isTrue();
    verify(observations).collectStandings(eq(table), eq(2L), any());
  }

  @Test
  @DisplayName("A self-contained grant uses the receipt time and needs no additional read")
  void completesOneAdmittedPage() {
    // Given
    URI url = publication("TEST");
    Target pool = target(url, "AX");
    when(http.page(url))
        .thenReturn(new ProviderResponse(group("AX", "M1").getBytes(FfvbPage.CHARSET), url, HTML));

    // When
    Runnable export = read(1, List.of(pool));

    // Then
    assertThat(export).isNull();
    verify(http).page(url);
    verify(observations)
        .submitCalendar(eq(pool), eq(1L), argThat(Calendar::complete), eq(HTML), any(), isNull());
    verifyNoMoreInteractions(http, observations);
  }

  @Test
  @DisplayName("A shared GET delivers ready roles to their owners before the one deferred CSV")
  void returnsSupplementToSelection() {
    // Given
    URI url = publication("TEST");
    String html = FORM + group("AX", "M1") + withoutClubs(group("BX", "M2"));
    when(http.page(url)).thenReturn(new ProviderResponse(html.getBytes(FfvbPage.CHARSET), url));
    when(http.postExport(eq(EXPORT), anyList(), any()))
        .thenReturn(new ProviderResponse(FfvbCalendarFixture.export("TEST", "M1", "M2"), EXPORT));
    PassageObservations other = mock(PassageObservations.class);
    UUID first = UUID.randomUUID();
    UUID second = UUID.randomUUID();
    Target ready = target(url, "AX");
    Target deferred = target(url, "BX");
    Target table = deferred.toBuilder().kind(CollectionTargetKindEnum.STANDINGS).build();
    List<Grant> grants =
        List.of(
            new Grant(first, 1, 7, ready, false),
            new Grant(second, 2, 4, deferred, false),
            new Grant(second, 2, 5, table, true));
    List<List<UUID>> confirmations = new ArrayList<>();

    // When
    Runnable export =
        passage.begin(
            url,
            grants,
            Set.of(),
            cycle -> first.equals(cycle) ? observations : other,
            unused -> {
              verifyNoInteractions(observations, other);
              confirmations.add(unused);
            });

    // Then
    assertThat(confirmations).containsExactly(List.of());
    verify(observations)
        .submitCalendar(eq(ready), eq(7L), argThat(Calendar::complete), any(), any(), isNull());
    verify(other).collectStandings(eq(table), eq(5L), any());
    verify(http).page(url);
    verifyNoMoreInteractions(http, observations, other);
    assertThat(export).isNotNull();
    export.run();
    verify(http).postExport(eq(EXPORT), anyList(), any());
    verify(other)
        .submitCalendar(eq(deferred), eq(4L), argThat(Calendar::complete), any(), any(), isNull());
    verifyNoMoreInteractions(http, observations, other);
  }

  @Test
  @DisplayName("An authorized redirect leaves the logical export pending until the final response")
  void countsOneRedirectedExport() {
    // Given
    URI url = publication("TEST");
    String html = FORM + withoutClubs(group("AX", "M1"));
    Instant received = clock.instant().minusSeconds(1);
    when(http.page(url))
        .thenReturn(
            new ProviderResponse(html.getBytes(FfvbPage.CHARSET), url, received.minusSeconds(28)));
    when(http.postExport(eq(EXPORT), anyList(), any()))
        .thenThrow(new FfvbRequestBudget.NextHop())
        .thenReturn(
            new ProviderResponse(FfvbCalendarFixture.export("TEST", "M1"), EXPORT, received));
    Grant grant = new Grant(UUID.randomUUID(), 1, 1, target(url, "AX"), false);
    Runnable export =
        passage.begin(url, List.of(grant), Set.of(), ignored -> observations, ignored -> {});

    // When
    assertThatThrownBy(export::run).isInstanceOf(FfvbRequestBudget.NextHop.class);
    assertThat(meters.find("collection.ffvb.export").counters()).isEmpty();
    verifyNoInteractions(observations);
    export.run();

    // Then
    assertThat(meters.get("collection.ffvb.export").tag("outcome", "success").counter().count())
        .isEqualTo(1);
    verify(observations)
        .submitCalendar(
            eq(grant.target()), eq(1L), argThat(Calendar::complete), eq(received), any(), isNull());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("A table check delivers a ready calendar first without requesting an optional CSV")
  void acceptsOnlyIndependentCalendars(boolean missing) {
    // Given
    URI url = publication("TEST");
    String html = FORM + group("AX", "M1");
    if (missing) {
      html = withoutClubs(html);
    }
    when(http.page(url)).thenReturn(new ProviderResponse(html.getBytes(FfvbPage.CHARSET), url));
    UUID cycle = UUID.randomUUID();
    Target calendar = target(url, "AX");
    Target table =
        calendar.toBuilder()
            .kind(CollectionTargetKindEnum.STANDINGS)
            .scopeId(UUID.randomUUID())
            .build();
    List<Grant> grants =
        List.of(new Grant(cycle, 1, 2, table, false), new Grant(cycle, 1, 2, calendar, true));
    List<List<UUID>> confirmations = new ArrayList<>();

    // When
    Runnable export =
        passage.begin(url, grants, Set.of(), ignored -> observations, confirmations::add);

    // Then
    assertThat(export).isNull();
    InOrder deliveries = inOrder(observations);
    if (missing) {
      assertThat(confirmations).containsExactly(List.of(calendar.scopeId()));
    } else {
      assertThat(confirmations).containsExactly(List.of());
      deliveries
          .verify(observations)
          .submitCalendar(
              eq(calendar), eq(2L), argThat(Calendar::complete), any(), any(), isNull());
    }
    deliveries.verify(observations).collectStandings(eq(table), eq(2L), any());
    verify(http).page(url);
    verifyNoMoreInteractions(http, observations);
  }

  @Test
  @DisplayName("An unconfirmed transport report stops every business write")
  void stopsOnUnconfirmedReport() {
    // Given
    URI url = publication("TEST");
    String html = group("AX", "M1");
    when(http.page(url)).thenReturn(new ProviderResponse(html.getBytes(FfvbPage.CHARSET), url));
    Grant grant = new Grant(UUID.randomUUID(), 1, 2, target(url, "AX"), false);
    CollectionBackendFailure unconfirmed =
        new CollectionBackendFailure(CollectionBackendFailure.Kind.UNCONFIRMED, null);

    // When / Then
    assertThatThrownBy(
            () ->
                passage.begin(
                    url,
                    List.of(grant),
                    Set.of(),
                    ignored -> observations,
                    unused -> {
                      throw unconfirmed;
                    }))
        .isSameAs(unconfirmed);
    verifyNoInteractions(observations);
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("A local refusal or interruption does not report an attempted page")
  void preservesUnsentGrant(boolean cancelled) {
    // Given
    URI url = publication("TEST");
    RuntimeException stopped =
        cancelled ? new CancellationException() : new PermitUnavailable(null);
    when(http.page(url)).thenThrow(stopped);
    Grant grant = new Grant(UUID.randomUUID(), 1, 2, target(url, "AX"), false);
    List<List<UUID>> confirmations = new ArrayList<>();

    // When / Then
    assertThatThrownBy(
            () ->
                passage.begin(
                    url, List.of(grant), Set.of(), ignored -> observations, confirmations::add))
        .isSameAs(stopped);
    assertThat(confirmations).isEmpty();
    verifyNoInteractions(observations);
  }

  @ParameterizedTest
  @CsvSource({"4,false", "4,true", "100,true"})
  @DisplayName("Admitted pools reuse one page and only missing identities require a shared export")
  void reusesOnePage(int admitted, boolean missing) {
    // Given
    URI url = publication("TEST");
    StringBuilder body = new StringBuilder(FORM.replace("value=E", "value=P")).append(FORM);
    List<String> matches = new ArrayList<>();
    List<Target> targets = new ArrayList<>();
    for (int i = 1; i <= admitted; i++) {
      body.append(group("P" + i, "M" + i));
      matches.add("M" + i);
      targets.add(target(url, "P" + i));
    }
    body.append(group("OTHER", "UNSELECTED"));
    matches.add("UNSELECTED");
    String html = body.toString();
    if (missing) {
      html = withoutClubs(html);
      when(http.postExport(eq(EXPORT), anyList(), eq(FfvbPage.CHARSET)))
          .thenReturn(
              new ProviderResponse(
                  FfvbCalendarFixture.export("TEST", matches.toArray(String[]::new)), EXPORT));
    }
    when(http.page(url))
        .thenReturn(new ProviderResponse(html.getBytes(FfvbPage.CHARSET), url, HTML));

    // When
    Runnable export = read(7, targets);
    if (missing) {
      assertThat(export).isNotNull();
      export.run();
    } else {
      assertThat(export).isNull();
    }

    // Then
    verify(http).page(url);
    ArgumentCaptor<Calendar> calendars = ArgumentCaptor.forClass(Calendar.class);
    verify(observations, times(admitted))
        .submitCalendar(
            any(),
            eq(7L),
            calendars.capture(),
            eq(missing ? HTML.plusSeconds(5) : HTML),
            any(),
            isNull());
    assertThat(calendars.getAllValues())
        .allMatch(Calendar::complete)
        .extracting(calendar -> calendar.matches().getFirst().nativeMatchReference())
        .containsExactlyElementsOf(matches.subList(0, admitted));
    if (missing) {
      verify(http)
          .postExport(
              eq(EXPORT),
              argThat(
                  fields ->
                      fields.size() == 8
                          && fields.stream()
                              .anyMatch(
                                  f ->
                                      f.getName().equals("cal_codpoule")
                                          && f.getValue().isEmpty())),
              eq(FfvbPage.CHARSET));
      assertThat(meters.get("collection.ffvb.export").tag("outcome", "success").counter().count())
          .isEqualTo(1);
    }
    verifyNoMoreInteractions(http);
    assertThat(meters.get("collection.ffvb.publication").tag("grouped", "true").counter().count())
        .isEqualTo(1);
  }

  @ParameterizedTest(name = "shared form division ''{0}'', eligible {1}")
  @CsvSource({"'', false", "OTHER, false", "DIV, true"})
  @DisplayName("A shared export requires a matching division on the admitted page")
  void checksSharedFormBeforeClubEnrichment(String division, boolean eligible) {
    // Given
    URI url = publication("TEST");
    String form = division.isEmpty() ? "" : FORM.replace("value=DIV", "value=" + division);
    String html = form + withoutClubs(group("AX", "M1"));
    when(http.page(url)).thenReturn(new ProviderResponse(html.getBytes(FfvbPage.CHARSET), url));
    Target target = target(url, "AX");
    if (eligible) {
      when(http.postExport(eq(EXPORT), anyList(), any()))
          .thenReturn(new ProviderResponse(FfvbCalendarFixture.export("TEST", "M1"), EXPORT));
    }

    // When
    Runnable export = read(10, List.of(target));

    // Then
    verify(http).page(url);
    if (eligible) {
      assertThat(export).isNotNull();
      export.run();
      verify(http).postExport(eq(EXPORT), anyList(), any());
      verify(observations)
          .submitCalendar(eq(target), eq(10L), argThat(Calendar::complete), any(), any(), isNull());
    } else {
      assertThat(export).isNull();
      verify(observations)
          .submitCalendar(
              eq(target),
              eq(10L),
              argThat(value -> !value.complete()),
              any(),
              any(),
              any(FfvbAcquisitionException.class));
    }
    verifyNoMoreInteractions(http, observations);
  }

  @Test
  @DisplayName(
      "A complete individual results form can identify the pool and supply its missing codes")
  void qualifiesIndividualForm() {
    // Given
    URI url = URI.create(publication("TEST").toString().replace("division=DIV", "poule=AX"));
    String form =
        FORM.replace("value=DIV", "value=''")
            .replace("name=cal_codpoule value=''", "name=cal_codpoule value=AX");
    String html = form + withoutClubs(FfvbCalendarFixture.fixtures("M1"));
    when(http.page(url)).thenReturn(new ProviderResponse(html.getBytes(FfvbPage.CHARSET), url));
    when(http.postExport(eq(EXPORT), anyList(), eq(FfvbPage.CHARSET)))
        .thenReturn(new ProviderResponse(FfvbCalendarFixture.export("TEST", "M1"), EXPORT));

    // When
    Runnable export = read(10, List.of(target(url, "AX")));
    assertThat(export).isNotNull();
    export.run();

    // Then
    verify(observations)
        .submitCalendar(
            any(),
            anyLong(),
            argThat(value -> value.complete() && value.matches().size() == 1),
            any(),
            any(),
            isNull());
    verify(http).page(url);
    verify(http).postExport(eq(EXPORT), anyList(), any());
    verifyNoMoreInteractions(http);
  }

  @Test
  @DisplayName("Standalone official tables use the original HTML even when the shared export fails")
  void retainsTable() {
    // Given
    URI url = publication("TEST");
    String page = FORM + withoutClubs(group("AX", "M1") + group("BX", "M2"));
    when(http.page(url)).thenReturn(new ProviderResponse(page.getBytes(FfvbPage.CHARSET), url));
    RuntimeException unavailable =
        new UncheckedIOException(new HttpResponseException(429, "private-provider-body"));
    when(http.postExport(eq(EXPORT), anyList(), any())).thenThrow(unavailable);
    Target calendar = target(url, "AX");
    Target table = calendar.toBuilder().kind(CollectionTargetKindEnum.STANDINGS).build();

    // When
    Runnable export = read(10, List.of(calendar, target(url, "BX"), table));
    assertThat(export).isNotNull();
    export.run();

    // Then
    verify(http).page(url);
    verify(http).postExport(eq(EXPORT), anyList(), any());
    verify(observations, times(2))
        .submitCalendar(
            any(),
            eq(10L),
            argThat(value -> !value.complete() && value.matches().isEmpty()),
            any(),
            any(),
            eq(unavailable));
    ArgumentCaptor<Function<Target, ProviderObservation<Standings>>> capture =
        ArgumentCaptor.captor();
    verify(observations).collectStandings(eq(table), eq(10L), capture.capture());
    ProviderObservation<Standings> result = capture.getValue().apply(table);
    assertThat(result.observedAt()).isEqualTo(HTML.plusSeconds(5));
    assertThat(result.observation().rows()).hasSize(2);
    assertThat(meters.get("collection.ffvb.export").tag("outcome", "failed").counter().count())
        .isEqualTo(1);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "method=post",
        "value=RES",
        "name=cal_codpoule",
        "name=rech_equipe",
        "action=vbspo_calendrier_export.php"
      })
  @DisplayName("A missing or incompatible form cannot widen the request or establish absence")
  void rejectsUnqualifiedExport(String field) {
    // Given
    URI url = publication("TEST");
    String html = FORM.replace(field, "") + withoutClubs(group("AX", "M1"));
    when(http.page(url)).thenReturn(new ProviderResponse(html.getBytes(FfvbPage.CHARSET), url));

    // When
    Runnable export = read(10, List.of(target(url, "AX")));

    // Then
    assertThat(export).isNull();
    verify(http).page(url);
    verifyNoMoreInteractions(http);
    verify(observations)
        .submitCalendar(
            any(),
            anyLong(),
            argThat(value -> !value.complete()),
            any(),
            any(),
            any(FfvbAcquisitionException.class));
  }

  @Test
  @DisplayName("An unrelated or filtered form cannot erase an independent HTML result or table")
  void keepsProvenNeighbors() {
    // Given
    URI url = publication("TEST");
    String html =
        FORM.replace("value=E", "value=P")
            + FORM.replace("</form>", "<input name='cal_codpoule[]' value='BX'></form>")
            + FORM.replace("2026/2027", "2025/2026")
            + FORM.replace("name=rech_equipe value=''", "name=rech_equipe value=Home")
            + group("AX", "M1")
            + withoutClubs(FfvbCalendarFixture.fixtures("M2").replace("Journée 01", "Journée 02"));
    when(http.page(url)).thenReturn(new ProviderResponse(html.getBytes(FfvbPage.CHARSET), url));
    Target calendar = target(url, "AX");
    Target table = calendar.toBuilder().kind(CollectionTargetKindEnum.STANDINGS).build();

    // When
    Runnable export = read(10, List.of(calendar, table));

    // Then
    assertThat(export).isNull();
    verify(http).page(url);
    verifyNoMoreInteractions(http);
    ArgumentCaptor<Calendar> capture = ArgumentCaptor.forClass(Calendar.class);
    verify(observations)
        .submitCalendar(
            eq(calendar),
            anyLong(),
            capture.capture(),
            any(),
            any(),
            any(FfvbAcquisitionException.class));
    assertThat(capture.getValue().complete()).isFalse();
    assertThat(capture.getValue().matches())
        .extracting(match -> match.nativeMatchReference())
        .containsExactly("M1");
    verify(observations).collectStandings(eq(table), eq(10L), any());
    assertThat(meters.get("collection.ffvb.export").tag("outcome", "unavailable").counter().count())
        .isEqualTo(1);
  }

  private Runnable read(long ordinal, List<Target> targets) {
    UUID cycle = UUID.randomUUID();
    List<Grant> grants =
        targets.stream().map(target -> new Grant(cycle, 1, ordinal, target, false)).toList();
    return passage.begin(
        targets.getFirst().url(),
        grants,
        Set.of(),
        ignored -> observations,
        unused -> assertThat(unused).isEmpty());
  }

  private static URI publication(String organizer) {
    return FfvbPage.complete(
        ROOT.resolve(
            "vbspo_calendrier.php?saison=2026/2027&codent=" + organizer + "&division=DIV"));
  }

  private static String withoutClubs(String html) {
    return html.replaceAll("<input type=hidden name=id_club value=[0-9]+>", "");
  }

  private static Target target(URI url, String pool) {
    UUID scope = UUID.randomUUID();
    return Target.builder()
        .scopeId(scope)
        .url(url)
        .kind(CollectionTargetKindEnum.CALENDAR)
        .poolId(scope)
        .seasonLabel("2026/2027")
        .organizerReference(FfvbPage.fields(url).get("codent"))
        .poolReference(pool)
        .competitionReference("DIV")
        .build();
  }
}
