package com.blockout.collector.acquisition.lnv;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.jsoup.nodes.Document;

/** Both PDF tabs share the match form. The initially selected Statistics tab has no PDF. */
final class LnvDocumentFixture {
  static final URI MATCH_PAGE =
      URI.create("https://lnv-web.dataproject.com/MatchStatistics.aspx?mID=990&ID=901");

  private LnvDocumentFixture() {}

  static Document documentTabs() {
    String html =
        """
        <form method=post action="MatchStatistics.aspx?mID=990&ID=901">
        <input type=hidden name=__VIEWSTATE value=synthetic-state>
        <input type=hidden name=__EVENTVALIDATION value=synthetic-validation>
        <input type=hidden name=filter value=first>
        <input type=hidden name=disabled-state value=not-submitted disabled>
        <select name=language><option value=fr selected>French</option></select>
        <input type=checkbox name=confirmed value=yes checked>
        <input type=checkbox name=unchecked value=no>
        <input type=submit name=previous-image value=Prev>
        <input type=hidden name=filter value=second>
        <input type=submit name=next-image value=Next>
        <input type=image name=image-button src=button.png>
        <input type=reset name=reset-button value=Reset>
        <button type=submit name=submit-button>Submit
          <input type=hidden name=button-state value=unselected>
        </button>
        <div id=NativeTabs><ul>
          <li class=rtsLI>Scoresheet</li>
          <li class=rtsLI>Statistics</li>
          <li class=rtsLI>DataVolley</li>
        </ul></div>
        <input type=hidden id=NativeTabs_State name=Native$Tabs$State value='{"selectedIndexes":["1"]}'>
        </form><script>
        $create(Telerik.Web.UI.RadTabStrip, {"_postBackReference":"__doPostBack('actual$Control','arguments')","clientStateFieldID":"NativeTabs_State","tabData":[{"value":"sheet"},{"value":"stats"},{"value":"volley"}]}, null, null, $get("NativeTabs"));
        </script>
        """;
    return LnvPage.parse(html.getBytes(StandardCharsets.UTF_8), MATCH_PAGE);
  }
}
