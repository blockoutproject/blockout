package com.blockout.collector.acquisition.ffvb;

/** One synthetic FFVB group with independently published matches and standings. */
public final class FfvbCalendarFixture {
  private FfvbCalendarFixture() {}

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
