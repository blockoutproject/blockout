package com.blockout.collector.acquisition.ffvb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.application.CollectionBackend.Grant;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.PassageObservations;
import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** One synthetic FFVB group with independently published matches and standings. */
public final class FfvbCalendarFixture {
  private static final URI ROOT = URI.create("https://www.ffvbbeach.org/ffvbapp/resu/");

  private FfvbCalendarFixture() {}

  static URI publication(String organizer) {
    return FfvbPage.complete(
        ROOT.resolve(
            "vbspo_calendrier.php?saison=2026/2027&codent=" + organizer + "&division=DIV"));
  }

  static String withoutClubs(String html) {
    return html.replaceAll("<input type=hidden name=id_club value=[0-9]+>", "");
  }

  static Target target(URI url, String pool) {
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

  /** Deliver one self-contained synthetic page under the roles and read order granted by F01. */
  public static void readPage(
      List<Grant> grants, PassageObservations observations, String page, Instant observedAt) {
    Grant first = grants.getFirst();
    URI url = FfvbPage.complete(first.target().url());
    ProviderHttpClient http = mock(ProviderHttpClient.class);
    when(http.page(url)).thenReturn(new ProviderResponse(page.getBytes(FfvbPage.CHARSET), url));
    FfvbPassage passage =
        new FfvbPassage(
            http,
            Clock.fixed(observedAt, ZoneOffset.UTC),
            new SimpleMeterRegistry(),
            new HashMap<>());
    Runnable continuation =
        passage.begin(
            url, grants, Set.of(), ignored -> observations, unused -> assertThat(unused).isEmpty());
    assertThat(continuation).isNull();
    verify(http).page(url);
    verifyNoMoreInteractions(http);
  }

  static String form(String organizer, String division) {
    return """
      <form method=post action=vbspo_calendrier_export.php>
        <input name=cal_codent value=%s><input name=cal_saison value='2026/2027'>
        <input name=cal_coddiv value=%s><input name=cal_codtour value=''>
        <input name=cal_codpoule value=''><input name=typ_edition value=E>
        <input name=type value=RES><input name=rech_equipe value=''>
      </form>
      """
        .formatted(organizer, division);
  }

  public static String group(String pool, String match) {
    return marker(pool) + standings() + fixtures(match);
  }

  public static byte[] export(String organizer, String... matches) {
    StringBuilder csv =
        new StringBuilder(
            "Entité;Jo;Match;Date;Heure;EQA_no;EQA_nom;EQB_no;EQB_nom;Set;Score;Total;Salle;Arb1;Arb2;\n");
    for (String match : matches) {
      csv.append(organizer)
          .append(";01;")
          .append(match)
          .append(
              ";2026-12-20;14:30;001;Home;002;Away;3/0;\"25-20,25-19,25-21\";75-60;\"Gym; Est\";;;\n");
    }
    return csv.toString().getBytes(FfvbPage.CHARSET);
  }

  static String marker(String pool) {
    return "<table><tr><td><input name=poule value='" + pool + "'></td></tr></table>";
  }

  static String standings() {
    return """
        <table>
          <tr><td></td><td>Équipe</td><td>Points</td><td>Jou.</td></tr>
          <tr><td>1.</td><td>Home</td><td>3</td><td>1</td></tr>
          <tr><td>2.</td><td>Away</td><td>0</td><td>1</td></tr>
        </table>
        """;
  }

  static String fixtures(String match) {
    return """
        <table>
          <tr><td colspan=12 class=lienblanc_pt>Journée 01</td></tr>
          <tr><td class=lienquestion_pt>%s</td><td>20/12/26</td><td>14:30</td>
              <td>Home<input type=hidden name=id_club value=001></td><td>-</td>
              <td>Away<input type=hidden name=id_club value=002></td>
              <td>3</td><td>0</td><td>25-20,25-19,25-21</td></tr>
        </table>
        """
        .formatted(match);
  }
}
