package com.blockout.backend.announcements;

import static com.blockout.backend.sporting.support.SportingImageFixture.image;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockout.backend.testsupport.InMemoryS3;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;

/** Qualifies the real published HTTP snapshot, media and F12 ordinary admission. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PublishedAnnouncementsIntegrationTest extends AnnouncementHttpFixture {
  @Autowired private InMemoryS3 storage;

  @Test
  @DisplayName("An ordinary guest sees both required null slots when nothing is published")
  void readsEmptySlots() throws Exception {
    mvc.perform(get(PUBLISHED))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.card").value(nullValue()))
        .andExpect(jsonPath("$.banner").value(nullValue()));
  }

  @Test
  @DisplayName("Guest reads include ordered original media and omit stale or ended references")
  void readsOnlyCurrentUnexpiredMedia() throws Exception {
    var first = new ImageFixture(image("PNG", 0x112233), "image/png");
    var second = new ImageFixture(image("JPEG", 0x445566), "image/jpeg");
    UUID older = seedCard(null, second);
    mvc.perform(get(imageUrl(older, 1))).andExpect(status().isOk());
    UUID banner = UUID.randomUUID();
    sql.update(
        "UPDATE announcement_slot SET publication_id = ?, banner_text = ?, "
            + "banner_tone = 'INFORMATIONAL' WHERE format = 'BANNER'",
        banner,
        "Calendriers disponibles");
    Instant end = NOW.plusSeconds(60);
    UUID active = seedCard(end, first, second);

    var snapshot = snapshot();
    assertThat(snapshot.at("/card/publicationId").asString()).isEqualTo(active.toString());
    assertThat(snapshot.at("/banner/publicationId").asString()).isEqualTo(banner.toString());
    assertThat(snapshot.at("/card/pages"))
        .extracting(page -> page.path("imageUrl").asString())
        .containsExactly(imageUrl(active, 1), imageUrl(active, 2));
    mvc.perform(get(imageUrl(active, 1)))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(content().contentType(first.mediaType()))
        .andExpect(content().bytes(first.bytes()));
    mvc.perform(get(imageUrl(active, 2)).with(principal(OTHER_OPERATOR)))
        .andExpect(status().isOk())
        .andExpect(content().contentType(second.mediaType()))
        .andExpect(content().bytes(second.bytes()));
    mvc.perform(get(imageUrl(active, 3))).andExpect(status().isNotFound());
    mvc.perform(get(imageUrl(older, 1))).andExpect(status().isNotFound());

    when(clock.instant()).thenReturn(end);
    mvc.perform(get(PUBLISHED))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.card").value(nullValue()))
        .andExpect(jsonPath("$.banner.publicationId").value(banner.toString()));
    mvc.perform(get(imageUrl(active, 1))).andExpect(status().isNotFound());
  }

  @Test
  @DisplayName("Public snapshot and media share maintenance and explicit current bypass admission")
  void admitsBothOrdinaryReadsDuringMaintenance() throws Exception {
    grant(OTHER_OPERATOR, "maintenance.bypass");
    byte[] png = image("PNG", 0x250024);
    UUID id = seedCard(null, new ImageFixture(png, "image/png"));
    String media = imageUrl(id, 1);
    maintenance(true);

    for (String endpoint : new String[] {PUBLISHED, media}) {
      mvc.perform(get(endpoint))
          .andExpect(status().isServiceUnavailable())
          .andExpect(header().string("Cache-Control", "no-store"))
          .andExpect(jsonPath("$.type").value("urn:blockout:problem:maintenance"));
      mvc.perform(get(endpoint).with(principal(OTHER_OPERATOR)))
          .andExpect(status().isServiceUnavailable());
      mvc.perform(get(endpoint).with(principal(OPERATOR)).header(BYPASS, "true"))
          .andExpect(status().isForbidden())
          .andExpect(jsonPath("$.type").value("urn:blockout:problem:forbidden"));
    }

    mvc.perform(get(PUBLISHED).with(principal(OTHER_OPERATOR)).header(BYPASS, "true"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.card.publicationId").value(id.toString()));
    mvc.perform(get(media).with(principal(OTHER_OPERATOR)).header(BYPASS, "true"))
        .andExpect(status().isOk())
        .andExpect(content().bytes(png));
    revoke(OTHER_OPERATOR, "maintenance.bypass");
    mvc.perform(get(media).with(principal(OTHER_OPERATOR)).header(BYPASS, "true"))
        .andExpect(status().isForbidden());
  }

  private UUID seedCard(Instant endsAt, ImageFixture... images) {
    UUID id = UUID.randomUUID();
    sql.update("DELETE FROM announcement_card_page");
    sql.update(
        "UPDATE announcement_slot SET publication_id = ?, ends_at = ?, card_text_mode = 'SHARED' "
            + "WHERE format = 'CARD'",
        id,
        endsAt == null ? null : Timestamp.from(endsAt));
    for (int index = 0; index < images.length; index++) {
      ImageFixture image = images[index];
      sql.update(
          "INSERT INTO announcement_card_page "
              + "(publication_id, position, object_key, media_type, width, height, alt_text) "
              + "VALUES (?, ?, ?, ?, 2, 2, ?)",
          id,
          index + 1,
          storage.putImage(image.bytes(), image.mediaType()),
          image.mediaType(),
          "Illustration du stage");
    }
    return id;
  }

  private record ImageFixture(byte[] bytes, String mediaType) {}
}
