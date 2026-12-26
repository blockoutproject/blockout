package com.blockout.collector.acquisition.ffvb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackend.Grant;
import com.blockout.collector.acquisition.application.CollectionBackend.Publication;
import com.blockout.collector.acquisition.application.CollectionBackend.SourceProposal;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.CollectorLifecycle;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.Entries;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.Read;
import com.blockout.collector.acquisition.application.PassageObservations;
import com.blockout.collector.acquisition.application.ProviderException.PermitUnavailable;
import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.application.SportingObservation.Pool;
import com.blockout.collector.acquisition.ffvb.FfvbSourceDiscovery.Directory;
import com.blockout.collector.acquisition.ffvb.FfvbSourceDiscovery.Traversal;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionSourceScopeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.collector.generated.ingestion.model.SourceValidationStateEnum;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

@DisplayName("FFVB seasonal entry and catalogue discovery")
class FfvbSourceDiscoveryTest {
  private static final URI ROOT = URI.create("https://www.ffvbbeach.org/ffvbapp/resu/");
  private static final URI MENU = ROOT.resolve("menu.php?codent=ORG");
  private static final String POOL = "vbspo_calendrier.php?saison=2026/2027&codent=ORG&poule=01";
  private static final String OPTION = "<option value='" + POOL + "'>Groupe 01</option>";
  private final ProviderHttpClient http = mock(ProviderHttpClient.class);
  private final CollectorLifecycle lifecycle = mock(CollectorLifecycle.class);
  private final Clock clock = Clock.systemUTC();
  private final FfvbSourceDiscovery source = reader(clock);
  private final Target target =
      Target.builder().url(MENU).seasonLabel("2026/2027").organizerReference("ORG").build();

  private FfvbSourceDiscovery reader(Clock time) {
    SimpleMeterRegistry meters = new SimpleMeterRegistry();
    return new FfvbSourceDiscovery(http, lifecycle, time, meters);
  }

  @Test
  @DisplayName("Directory discovery yields between links and a local refusal keeps the same turn")
  void yieldsToOtherDirectories() {
    // Given
    Entries entries = mock(Entries.class);
    URI root = FfvbSourceDiscovery.ENTRIES.getFirst().url();
    PermitUnavailable refused = new PermitUnavailable(null);
    when(http.currentEntryPage(root))
        .thenReturn(page(root, "<iframe src='" + MENU + "'></iframe>"));
    when(http.currentEntryPage(MENU)).thenThrow(refused).thenReturn(page(MENU, selector(OPTION)));
    when(entries.propose(any(), any(), any())).thenReturn(true);
    Directory first = source.directories(entries, Instant.EPOCH).getFirst();

    // When / Then
    assertThat(first.due()).isEqualTo(Instant.EPOCH);
    assertThat(first.url()).isEqualTo(root);
    assertThat(first.next()).isFalse();
    verify(http).currentEntryPage(root);
    verifyNoMoreInteractions(http);
    assertThat(first.url()).isEqualTo(MENU);
    assertThatThrownBy(first::next).isSameAs(refused);
    assertThat(first.url()).isEqualTo(MENU);
    verifyNoInteractions(entries);
    assertThat(first.next()).isTrue();
    verify(http, times(2)).currentEntryPage(MENU);
    verify(entries).report("ffvb-" + CollectionSourceScopeEnum.NATIONAL.getValue(), true);
  }

  @Test
  @DisplayName("An unsuccessful directory becomes eligible again at thirty minutes")
  void retriesOnlyFailedDirectories() {
    // Given
    FfvbSourceDiscovery reader = reader(Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
    Entries entries = mock(Entries.class);
    Directory first = reader.directories(entries, Instant.EPOCH).getFirst();
    URI root = first.url();
    when(http.currentEntryPage(root)).thenReturn(page(root, ""));

    // When
    assertThat(first.next()).isTrue();

    // Then
    Instant retry = Instant.EPOCH.plus(Duration.ofMinutes(30));
    assertThat(reader.directories(entries, retry.minusMillis(1)))
        .extracting(Directory::url)
        .doesNotContain(root);
    assertThat(reader.directories(entries, retry))
        .filteredOn(directory -> root.equals(directory.url()))
        .extracting(Directory::due)
        .containsExactly(retry);
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("Validation keeps the current link after an interruption or a local refusal")
  void keepsCurrentValidationLink(boolean cancelled) {
    // Given
    URI root = ROOT.resolve("root.php");
    CollectionBackend.Candidate candidate =
        new CollectionBackend.Candidate(root, "2026/2027", CollectionProviderEnum.FFVB, "ORG");
    RuntimeException stopped =
        cancelled ? new CancellationException() : new PermitUnavailable(null);
    when(http.page(root)).thenReturn(page(root, "<iframe src='" + MENU + "'></iframe>"));
    when(http.page(MENU)).thenThrow(stopped).thenReturn(page(MENU, selector(OPTION)));
    Traversal traversal = source.traversal(candidate);

    // When / Then
    assertThat(traversal.url()).isEqualTo(root);
    assertThat(traversal.next(() -> 1)).isNull();
    verify(http).page(root);
    verifyNoMoreInteractions(http);
    assertThat(traversal.url()).isEqualTo(MENU);
    assertThatThrownBy(() -> traversal.next(() -> 2)).isSameAs(stopped);
    assertThat(traversal.url()).isEqualTo(MENU);
    Read read = traversal.next(() -> 3);
    assertThat(source.qualification(candidate, read).state())
        .isEqualTo(SourceValidationStateEnum.QUALIFIED);
    verify(http, times(2)).page(MENU);
  }

  @Test
  @DisplayName("Three directories lead to distinct current menus without fetching every calendar")
  void followsPublishedDirectories() {
    // Given
    URI frame = ROOT.resolve("season.htm");
    URI national = ROOT.resolve("selector.htm");
    URI regional = ROOT.resolve("menu.php?codent=REG");
    URI departmental = ROOT.resolve("menu.php?codent=DEP");
    URI first = FfvbSourceDiscovery.ENTRIES.get(0).url();
    URI second = FfvbSourceDiscovery.ENTRIES.get(1).url();
    URI third = FfvbSourceDiscovery.ENTRIES.get(2).url();
    Map<URI, String> pages =
        Map.of(
            first,
            "<select><option value='" + frame + "'>National</option></select>",
            frame,
            "<frameset><frame src='selector.htm'></frameset>",
            national,
            selector(OPTION),
            second,
            "<a href='"
                + regional
                + "'>Ligue exemple</a><a href='"
                + ROOT.resolve("menu.php?codent=LIRE")
                + "'>Excluded</a>",
            regional,
            menu("REG"),
            third,
            "<a href='" + departmental + "'>Comité exemple</a>",
            departmental,
            menu("DEP")
                .replace(
                    "</ul>",
                    "<li><a href='vbspo_calendrier.php?poule=bad'>Unusable</a></li></ul>"));
    List<URI> requests = new ArrayList<>();
    when(http.currentEntryPage(any()))
        .thenAnswer(
            call -> {
              URI url = call.getArgument(0);
              requests.add(url);
              return page(url, pages.get(url));
            });
    CollectionBackend backend = mock(CollectionBackend.class);
    DiscoverSeasonSources discovery =
        new DiscoverSeasonSources(
            Map.of(CollectionProviderEnum.FFVB, source), backend, lifecycle, clock);

    // When
    visitDirectories(source, discovery, clock);

    // Then
    assertThat(requests)
        .containsExactly(first, frame, national, second, regional, third, departmental);
    ArgumentCaptor<SourceProposal> proposals = ArgumentCaptor.captor();
    verify(backend, times(3)).observeSource(proposals.capture());
    assertThat(proposals.getAllValues())
        .extracting(SourceProposal::candidateUrl)
        .containsExactly(national, regional, departmental);
    assertThat(proposals.getAllValues())
        .extracting(SourceProposal::scope)
        .containsExactly(
            CollectionSourceScopeEnum.NATIONAL,
            CollectionSourceScopeEnum.REGIONAL,
            CollectionSourceScopeEnum.DEPARTMENTAL);
    assertThat(proposals.getAllValues())
        .extracting(SourceProposal::displayName)
        .containsExactly("Championnats nationaux", "Ligue exemple", "Comité exemple");
    assertThat(proposals.getAllValues()).extracting(SourceProposal::startYear).containsOnly(2026L);
  }

  @Test
  @DisplayName("FFVB discovers all three directories immediately then spreads them over six hours")
  void spreadsDirectoryRefreshes() {
    // Given
    Clock time = mock(Clock.class);
    CollectionBackend backend = mock(CollectionBackend.class);
    FfvbSourceDiscovery reader = reader(time);
    DiscoverSeasonSources discovery =
        new DiscoverSeasonSources(
            Map.of(CollectionProviderEnum.FFVB, reader), backend, lifecycle, time);
    URI national = FfvbSourceDiscovery.ENTRIES.get(0).url();
    URI regional = FfvbSourceDiscovery.ENTRIES.get(1).url();
    URI departmental = FfvbSourceDiscovery.ENTRIES.get(2).url();
    List<URI> directories = new ArrayList<>();
    when(http.currentEntryPage(any()))
        .thenAnswer(
            call -> {
              URI address = call.getArgument(0);
              if (address.equals(MENU)) {
                return page(MENU, selector(OPTION));
              }
              directories.add(address);
              return page(address, "<iframe src='" + MENU + "'></iframe>");
            });

    // When
    List<List<URI>> visits = new ArrayList<>();
    for (int hour : List.of(0, 1, 2, 4, 6, 8)) {
      directories.clear();
      when(time.instant()).thenReturn(Instant.EPOCH.plusSeconds(hour * 3600L));
      visitDirectories(reader, discovery, time);
      visits.add(List.copyOf(directories));
    }

    // Then
    assertThat(visits)
        .containsExactly(
            List.of(national, regional, departmental),
            List.of(),
            List.of(national),
            List.of(regional),
            List.of(departmental),
            List.of(national));
  }

  @Test
  @DisplayName("A redirected directory cannot attach another level to the requested entry")
  void refusesCrossLevelRedirects() {
    // Given
    URI other = FfvbSourceDiscovery.ENTRIES.get(1).url();
    when(http.currentEntryPage(any()))
        .thenAnswer(
            call -> {
              URI address = call.getArgument(0);
              if (address.equals(FfvbSourceDiscovery.ENTRIES.getFirst().url())) {
                return page(other, "<a href='" + MENU + "'>Wrong level</a>");
              }
              return page(address, address.equals(MENU) ? selector(OPTION) : "");
            });
    CollectionBackend backend = mock(CollectionBackend.class);
    DiscoverSeasonSources discovery =
        new DiscoverSeasonSources(
            Map.of(CollectionProviderEnum.FFVB, source), backend, lifecycle, clock);

    // When
    visitDirectories(source, discovery, clock);

    // Then
    verify(http, times(3)).currentEntryPage(any());
    verify(backend, times(0)).observeSource(any());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"selector.htm", "selector.htm?codent=OTHER", "selector.htm?saison=2025/2026"})
  @DisplayName(
      "A frame cannot switch its organizer or season, or resolve ambiguity by option order")
  void rejectsAmbiguousSeason(String frame) {
    // Given
    URI national = ROOT.resolve("selector.htm");
    URI parent = ROOT.resolve(frame);
    String options =
        parent.equals(national) ? OPTION + OPTION.replace("2026/2027", "2025/2026") : OPTION;
    when(http.currentEntryPage(any()))
        .thenAnswer(
            call -> {
              URI url = call.getArgument(0);
              if (url.equals(national)) {
                return page(url, selector(options));
              }
              return page(
                  url, "<iframe src='" + (url.equals(parent) ? national : parent) + "'></iframe>");
            });
    CollectionBackend backend = mock(CollectionBackend.class);
    DiscoverSeasonSources discovery =
        new DiscoverSeasonSources(
            Map.of(CollectionProviderEnum.FFVB, source), backend, lifecycle, clock);

    // When
    visitDirectories(source, discovery, clock);

    // Then
    verifyNoMoreInteractions(backend);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("A shared round can retain an existing link only for a group showing both roles")
  void discoversSharedRound(boolean bothRoles) {
    // Given
    String round = "vbspo_calendrier.php?saison=2026/2027&codent=ORG&division=U18&tour=01";
    String link = "<option value='" + round + "'>Tour 01</option>";
    URI complete = FfvbPage.complete(ROOT.resolve(round));
    String individual = round.replace("division=U18", "poule=AX&coddiv=U18");
    when(http.page(MENU))
        .thenReturn(
            page(
                MENU,
                selector(link + link + "<option value='" + individual + "'>Groupe AX</option>")));
    String group =
        bothRoles ? FfvbCalendarFixture.group("AX", "M1") : FfvbCalendarFixture.marker("AX");
    String html = group + FfvbCalendarFixture.marker("AY");
    when(http.page(complete))
        .thenReturn(new ProviderResponse(html.getBytes(FfvbPage.CHARSET), complete, Instant.EPOCH));
    AtomicLong ordinal = new AtomicLong();
    Traversal traversal = source.traversal(target);

    // When
    assertThat(traversal.next(ordinal::incrementAndGet)).isNull();
    assertThat(traversal.url()).isEqualTo(complete);
    Read read = traversal.next(ordinal::incrementAndGet);

    // Then
    assertThat(read.catalog().complete()).isTrue();
    assertThat(read.catalog().pools()).extracting(Pool::poolReference).containsExactly("AX", "AY");
    assertThat(read.catalog().pools()).extracting(Pool::tourReference).containsOnly("01");
    assertThat(read.catalog().pools()).extracting(Pool::packReference).containsOnly("Elite");
    assertThat(read.catalog().pools())
        .extracting(Pool::calendarUrl)
        .containsExactly(FfvbPage.complete(ROOT.resolve(individual)), complete);
    if (bothRoles) {
      assertThat(read.sharedPages())
          .containsOnly(Map.entry(FfvbPage.complete(ROOT.resolve(individual)), complete));
    } else {
      assertThat(read.sharedPages()).isEmpty();
    }
    assertThat(ordinal.get()).isEqualTo(2);
    assertThat(read.observedAt()).isEqualTo(Instant.EPOCH);
    verify(http).page(MENU);
    verify(http).page(complete);
    verifyNoMoreInteractions(http);
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({
    "same,true,true",
    "blankStat,true,true",
    "optionalTable,true,false",
    "firstScore,true,true",
    "missingClubs,,true",
    "unreadableTime,,true",
    "unreadableTotal,,true",
    "invalidPoints,,true",
    "partialConflict,false,true",
    "noForm,,true",
    "noFormScore,false,true",
    "noFormClub,false,true",
    "partial,,true",
    "samePoints,true,true",
    "day,false,true",
    "score,false,true",
    "sets,false,true",
    "participants,false,true",
    "reference,false,true",
    "table,true,false"
  })
  @DisplayName(
      "Only the next admitted individual read compares each registered role before delivery")
  void comparesBeforeHandoff(String variation, Boolean matches, boolean standings) {
    // Given
    String round = POOL.replace("poule=01", "division=U18&tour=01");
    String single = POOL.replace("poule=01", "poule=AX&coddiv=U18&tour=01");
    URI shared = FfvbPage.complete(ROOT.resolve(round));
    URI individual = FfvbPage.complete(ROOT.resolve(single));
    when(http.page(MENU))
        .thenReturn(
            page(MENU, selector(OPTION.replace(POOL, single) + OPTION.replace(POOL, round))));
    String original = FfvbCalendarFixture.group("AX", "M1");
    String alternative =
        switch (variation) {
          case "firstScore" ->
              original.replace(
                  "<td>3</td><td>0</td><td>25-20,25-19,25-21</td>", "<td></td><td></td><td></td>");
          case "missingClubs" ->
              FfvbCalendarFixture.form("ORG", "U18")
                      .replace("cal_codtour value=''", "cal_codtour value=01")
                  + FfvbCalendarFixture.withoutClubs(original);
          case "noForm" -> FfvbCalendarFixture.withoutClubs(original);
          case "noFormScore" ->
              FfvbCalendarFixture.withoutClubs(original)
                  .replace("<td>3</td><td>0</td>", "<td>3</td><td>1</td>");
          case "noFormClub" ->
              original.replace("value=001", "value=009").replace("value=002", "value=''");
          case "partial", "partialConflict" ->
              (variation.equals("partial") ? original : original.replace("value=001", "value=009"))
                  + FfvbCalendarFixture.fixtures("M2")
                      .replace("Journée 01", "Journée 02")
                      .replace("Home<input", "<input");
          case "unreadableTime" ->
              FfvbCalendarFixture.withoutClubs(original.replace("14:30", "invalid"));
          case "unreadableTotal" ->
              FfvbCalendarFixture.withoutClubs(
                  original.replace("<td>3</td><td>0</td>", "<td>?</td><td></td>"));
          case "invalidPoints" -> original.replace("25-21", "invalid");
          case "samePoints" -> original.replace("25-21", "25 : 21");
          case "day" -> original.replace("Journée 01", "Journée 02");
          case "sets" -> original.replace("25-21", "25-22");
          case "score" -> original.replace("<td>3</td><td>0</td>", "<td>3</td><td>1</td>");
          case "participants" -> original.replace("Home<input", "Away<input");
          case "reference" -> original.replace("M1", "M2");
          case "blankStat" -> original.replace("<td>3</td><td>1</td>", "<td></td><td>1</td>");
          case "table", "optionalTable" ->
              original.replace("<td>3</td><td>1</td>", "<td>2</td><td>1</td>");
          default -> original;
        };
    when(http.page(shared)).thenReturn(page(shared, alternative));
    when(http.page(individual)).thenReturn(page(individual, original));
    UUID binding = UUID.randomUUID();
    UUID pool = UUID.randomUUID();
    Target calendar =
        target.toBuilder()
            .sourceBindingId(binding)
            .scopeId(pool)
            .poolId(pool)
            .competitionReference("U18")
            .tourReference("01")
            .poolReference("AX")
            .groupReference("AX")
            .kind(CollectionTargetKindEnum.CALENDAR)
            .url(individual)
            .build();
    Target table = calendar.toBuilder().kind(CollectionTargetKindEnum.STANDINGS).build();
    Traversal traversal = source.traversal(target);
    Read read = finish(traversal);
    assertThat(read.sharedPages()).containsOnly(Map.entry(individual, shared));
    traversal.register(binding, List.of(new Publication(pool, individual, shared, false, null)));
    PassageObservations owner = mock(PassageObservations.class);
    UUID cycle = UUID.randomUUID();
    Publication verified = new Publication(pool, individual, shared, true, null);
    Publication disagreement = new Publication(pool, individual, shared, false, true);

    // When
    source
        .passage()
        .begin(
            individual,
            List.of(
                new Grant(cycle, 1, 3, calendar, false),
                new Grant(cycle, 1, 4, table, variation.equals("optionalTable"))),
            Set.of(),
            ignored -> owner,
            unused -> assertThat(unused).isEmpty());

    // Then
    if (matches == null) {
      verify(owner).submitCalendar(eq(calendar), eq(3L), any(), any(), any(), isNull(), isNull());
    } else if (matches) {
      verify(owner)
          .submitCalendar(eq(calendar), eq(3L), any(), any(), any(), isNull(), eq(verified));
    } else {
      verify(owner).acquisitionFailed(eq(calendar), eq(3L), any(), eq(disagreement));
    }
    if (standings) {
      verify(owner).collectStandings(eq(table), eq(4L), any(), eq(verified));
    } else {
      verify(owner).acquisitionFailed(eq(table), eq(4L), any(), eq(disagreement));
    }
    verifyNoMoreInteractions(owner);
    verify(http).page(MENU);
    verify(http).page(shared);
    verify(http).page(individual);
    verifyNoMoreInteractions(http);
  }

  @ParameterizedTest(name = "individual {0}, group {1}, packs {2}/{3}")
  @CsvSource({
    "poule=AX&coddiv=U18&tour=02, AX, Elite, Elite",
    "poule=AX&coddiv=U19&tour=01, AX, Elite, Elite",
    "poule=AX&coddiv=U18&tour=01, AY, Elite, Elite",
    "poule=AX&coddiv=U18&tour=01, AX, Other, Elite",
    "poule=AX&tour=01, AX, U18, U18"
  })
  @DisplayName("A similar reference or heading cannot establish sharing")
  void requiresExplicitSharedContext(
      String individual, String group, String pack, String sharedPack) {
    // Given
    String round = POOL.replace("poule=01", "division=U18&tour=01");
    URI shared = FfvbPage.complete(ROOT.resolve(round));
    String individualLink = OPTION.replace("poule=01", individual);
    String sharedLink = OPTION.replace(POOL, round);
    when(http.page(MENU))
        .thenReturn(
            page(
                MENU,
                selector(individualLink).replace("Elite", pack)
                    + selector(sharedLink).replace("Elite", sharedPack)));
    when(http.page(shared)).thenReturn(page(shared, FfvbCalendarFixture.group(group, "M1")));

    // When
    Read read = finish(source.traversal(target));

    // Then
    assertThat(read.sharedPages()).isEmpty();
    verify(http).page(shared);
  }

  @Test
  @DisplayName("Competing division links cannot silently select the first shared calendar")
  void rejectsAmbiguousSharedPages() {
    // Given
    String individual = POOL.replace("poule=01", "poule=AX&coddiv=U18&tour=01");
    String round = POOL.replace("poule=01", "division=U18&tour=01");
    String alternate = round + "&equipe=";
    when(http.page(MENU))
        .thenReturn(
            page(
                MENU,
                selector(
                    OPTION.replace(POOL, individual)
                        + OPTION.replace(POOL, round)
                        + OPTION.replace(POOL, alternate))));
    for (String link : List.of(round, alternate)) {
      URI address = FfvbPage.complete(ROOT.resolve(link));
      String group =
          link.equals(round)
              ? FfvbCalendarFixture.group("AX", "M1")
              : FfvbCalendarFixture.marker("AX");
      when(http.page(address)).thenReturn(page(address, group));
    }

    // When
    Read read = finish(source.traversal(target));

    // Then
    assertThat(read.sharedPages()).isEmpty();
    assertThat(read.catalog().complete()).isFalse();
    assertThat(read.catalog().pools())
        .singleElement()
        .extracting(Pool::calendarUrl)
        .isEqualTo(FfvbPage.complete(ROOT.resolve(individual)));
  }

  @Test
  @DisplayName("An interrupted shared read cannot finish the catalogue as a partial success")
  void stopsDuringSharedRead() {
    // Given
    String shared = POOL.replace("poule=01", "division=U18&tour=01");
    when(http.page(MENU)).thenReturn(page(MENU, selector(OPTION.replace(POOL, shared))));
    when(http.page(FfvbPage.complete(ROOT.resolve(shared)))).thenThrow(new CancellationException());

    // When / Then
    assertThatThrownBy(() -> finish(source.traversal(target)))
        .isInstanceOf(CancellationException.class);
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("Only a complete redirected menu covers a later explicit link to the same URL")
  void reusesCompleteRedirect(boolean partial) {
    // Given
    URI root = ROOT.resolve("root.php");
    URI alias = ROOT.resolve("alias.php");
    when(http.page(root))
        .thenReturn(
            page(
                root,
                """
        <a href='#results'>Here</a><a href='saisie_resu.php'>Enter</a>
        <a href='vbspo_calendrier_export.php'>Export</a><a href='ffvolley_fdme.php'>Document</a>
        <iframe src='alias.php'></iframe><a href='menu.php?codent=ORG'>Menu</a>
        """));
    String extra =
        partial ? "<option value='" + POOL.replace("ORG", "OTHER") + "'>Foreign</option>" : "";
    when(http.page(alias)).thenReturn(page(MENU, selector(OPTION + extra)));
    if (partial) {
      when(http.page(MENU)).thenReturn(page(MENU, selector(OPTION)));
    }

    // When
    Read read = finish(source.traversal(target.toBuilder().url(root).build()));

    // Then
    assertThat(read.catalog().complete()).isEqualTo(!partial);
    assertThat(read.catalog().pools())
        .singleElement()
        .satisfies(
            pool -> {
              assertThat(pool.poolReference()).isEqualTo("01");
              assertThat(pool.packReference()).isEqualTo("Elite");
              assertThat(FfvbPage.fields(pool.calendarUrl())).containsEntry("calend", "COMPLET");
            });
    verify(http, times(partial ? 1 : 0)).page(MENU);
    verify(http, times(partial ? 3 : 2)).page(any());
  }

  @Test
  @DisplayName("Conflicting identities are withheld without losing other pools or mixing rounds")
  void isolatesConflicts() {
    // Given
    String next = OPTION.replace("&poule=01", "&poule=02&tour=1");
    String links =
        OPTION
            + OPTION.replace("Groupe 01", "Other name")
            + next
            + next.replace("tour=1", "tour=2")
            + OPTION.replace("Groupe 01", "CDF").replace("poule=01", "poule=03");
    when(http.page(MENU)).thenReturn(page(MENU, selector(links)));

    // When
    Read read = finish(source.traversal(target));

    // Then
    assertThat(read.catalog().complete()).isFalse();
    assertThat(read.catalog().pools()).extracting(Pool::tourReference).containsExactly("1", "2");
    assertThat(read.catalog().pools()).extracting(Pool::groupReference).containsOnly("02");
  }

  @Test
  @DisplayName(
      "Historical qualification requires a complete menu for the requested organizer and season")
  void requiresQualifiedHistory() {
    // Given
    CollectionBackend.Candidate candidate =
        new CollectionBackend.Candidate(MENU, "2026/2027", CollectionProviderEnum.FFVB, "ORG");
    when(http.page(MENU))
        .thenReturn(
            page(MENU, selector(OPTION + "<option value='vbspo_calendrier.php'>Broken</option>")),
            page(MENU, selector(OPTION)),
            page(MENU, "<input name=codent value=OTHER>" + selector(OPTION)),
            page(MENU, selector(OPTION.replace("2026/2027", "2025/2026"))));

    // When / Then
    assertThat(source.qualification(candidate, finish(source.traversal(candidate))).state())
        .isEqualTo(SourceValidationStateEnum.INVALID);
    assertThat(source.qualification(candidate, finish(source.traversal(candidate))).state())
        .isEqualTo(SourceValidationStateEnum.QUALIFIED);
    assertThatThrownBy(() -> finish(source.traversal(candidate)))
        .isInstanceOf(FfvbAcquisitionException.class);
    assertThatThrownBy(() -> finish(source.traversal(candidate)))
        .isInstanceOf(FfvbAcquisitionException.class);
  }

  @Test
  @DisplayName("A redirected or foreign candidate cannot change the approved source")
  void rejectsForeignMenu() {
    // Given
    URI foreign = URI.create("https://example.invalid/ffvbapp/resu/menu.php");
    when(http.page(MENU)).thenReturn(page(foreign, selector(OPTION)));

    // When / Then
    assertThatThrownBy(() -> finish(source.traversal(target)))
        .isInstanceOf(FfvbAcquisitionException.class);
    assertThatThrownBy(() -> finish(source.traversal(target.toBuilder().url(foreign).build())))
        .isInstanceOf(FfvbAcquisitionException.class);
    verify(http).page(MENU);
    verifyNoMoreInteractions(http);
  }

  @Test
  @DisplayName("Only an identified empty menu can establish catalogue absence")
  void qualifiesEmptyMenu() {
    // Given
    String season = "<input name=saison value='2026/2027'>";
    when(http.page(MENU))
        .thenReturn(
            page(MENU, season + "<ul id=menu><li>Compétitions</li></ul>"), page(MENU, season));

    // When / Then
    assertThat(finish(source.traversal(target)).catalog().complete()).isTrue();
    assertThatThrownBy(() -> finish(source.traversal(target)))
        .isInstanceOf(FfvbAcquisitionException.class);
  }

  @Test
  @DisplayName("An unknown competition leaf cannot turn retained pools into confirmed absences")
  void keepsUnknownCompetitionLinksPartial() {
    // Given
    String menu = "<input name=saison value='2026/2027'>" + menu("ORG");
    String unknown = "<li><a href='other.php?poule=02'>B</a></li>";
    when(http.page(MENU))
        .thenReturn(
            page(MENU, menu.replace("vbspo_calendrier.php", "other.php")),
            page(MENU, menu.replace(POOL, "")),
            page(MENU, menu.replace(" href='" + POOL + "'", "")),
            page(MENU, menu.replace("</li></ul></li>", "</li>" + unknown + "</ul></li>")),
            page(MENU, selector(OPTION + "<option value='other.php?poule=02'>B</option>")));

    // When / Then
    for (int count : List.of(0, 0, 0, 1, 1)) {
      Read read = finish(source.traversal(target));
      assertThat(read.catalog().complete()).isFalse();
      assertThat(read.catalog().pools()).hasSize(count);
    }
  }

  @Test
  @DisplayName(
      "A contradictory frame cannot discard an independent menu or prove complete coverage")
  void isolatesBrokenNavigation() {
    // Given
    URI root = ROOT.resolve("root.php");
    when(http.page(root))
        .thenReturn(
            page(
                root,
                "<iframe src='bad.php?codent=ORG&codent=OTHER'></iframe>"
                    + "<iframe src='menu.php?codent=ORG'></iframe>"));
    when(http.page(MENU)).thenReturn(page(MENU, selector(OPTION)));

    // When
    Read read = finish(source.traversal(target.toBuilder().url(root).build()));

    // Then
    assertThat(read.catalog().complete()).isFalse();
    assertThat(read.catalog().pools()).extracting(Pool::poolReference).containsExactly("01");
    verify(http, times(2)).page(any());
  }

  private static void visitDirectories(
      FfvbSourceDiscovery source, DiscoverSeasonSources discovery, Clock clock) {
    Entries entries = discovery.entries(CollectionProviderEnum.FFVB);
    for (Directory directory : source.directories(entries, clock.instant())) {
      boolean complete;
      do {
        complete = directory.next();
      } while (!complete);
    }
  }

  private static Read finish(Traversal traversal) {
    AtomicLong ordinal = new AtomicLong();
    Read read;
    do {
      read = traversal.next(ordinal::incrementAndGet);
    } while (read == null);
    return read;
  }

  private static String selector(String options) {
    return "<form><span>Elite</span><select>" + options + "</select></form>";
  }

  private static String menu(String organizer) {
    return "<ul id=menu><li><a>Compétitions</a><ul><li><a>M18</a><ul><li><a href='"
        + POOL.replace("ORG", organizer)
        + "'>A</a></li></ul></li></ul></li></ul>";
  }

  private static ProviderResponse page(URI url, String html) {
    return new ProviderResponse(html.getBytes(FfvbPage.CHARSET), url);
  }
}
