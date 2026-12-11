package com.blockout.backend.announcements;

import static com.blockout.backend.sporting.support.SportingImageFixture.image;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockout.backend.testsupport.InMemoryS3;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.postgresql.PostgreSQLContainer;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import tools.jackson.databind.node.ObjectNode;

/** Qualifies operator commands against restricted PostgreSQL and the private S3 client boundary. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AnnouncementSettingsIntegrationTest extends AnnouncementHttpFixture {
  private static final int FIVE_MIB = 5 * 1024 * 1024;
  @Autowired private PostgreSQLContainer database;
  @MockitoSpyBean private InMemoryS3 storage;

  @Test
  @DisplayName("Only the current announcement grant enables settings and commands in maintenance")
  void checksCurrentGrantDuringMaintenance() throws Exception {
    maintenance(true);
    mvc.perform(get(SETTINGS)).andExpect(status().isUnauthorized());
    mvc.perform(get(SETTINGS).with(principal(OTHER_OPERATOR))).andExpect(status().isForbidden());
    mvc.perform(
            publicationRequest("banner", banner(null, null, "Refusé"))
                .with(principal(OTHER_OPERATOR)))
        .andExpect(status().isForbidden());

    grant(OPERATOR, MANAGE);
    mvc.perform(get(SETTINGS).with(principal(OPERATOR)))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.banner.publicationId").value(nullValue()));
    mvc.perform(get("/accounts/me").with(principal(OPERATOR)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.permissions.manageAnnouncements").value(true));
    UUID id = publish("banner", banner(null, null, "Calendriers disponibles"));

    revoke(OPERATOR, MANAGE);
    mvc.perform(get(SETTINGS).with(principal(OPERATOR))).andExpect(status().isForbidden());
    mvc.perform(
            publicationRequest("banner", banner(id, null, "Interdit")).with(principal(OPERATOR)))
        .andExpect(status().isForbidden());
    mvc.perform(delete(withdrawal("banner", id)).with(principal(OPERATOR)))
        .andExpect(status().isForbidden());

    maintenance(false);
    assertThat(snapshot().at("/banner/publicationId").asString()).isEqualTo(id.toString());
  }

  @Test
  @DisplayName("Replacing or withdrawing targets one slot and never restores the old publication")
  void explicitlyReplacesAndWithdraws() throws Exception {
    grant(OPERATOR, MANAGE);
    byte[] png = image("PNG", 0x112233);
    List<PutObjectRequest> original = observeUploads(false);
    UUID card = publish("card", card(null, null, 1), png);
    UUID first = publish("banner", banner(null, null, "À consulter"));
    UUID second = publish("banner", banner(first, null, "À consulter"));
    assertThat(second).isNotEqualTo(first);

    mvc.perform(
            publicationRequest("banner", banner(first, null, "Publication obsolète"))
                .with(principal(OPERATOR)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.type").value(STALE_REVISION));
    mvc.perform(delete(withdrawal("banner", first)).with(principal(OPERATOR)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.type").value(STALE_REVISION));
    assertThat(snapshot().at("/banner/publicationId").asString()).isEqualTo(second.toString());

    mvc.perform(delete(withdrawal("banner", second)).with(principal(OPERATOR)))
        .andExpect(status().isNoContent());
    mvc.perform(delete(withdrawal("banner", second)).with(principal(OPERATOR)))
        .andExpect(status().isNoContent());
    mvc.perform(get(PUBLISHED))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.banner").value(nullValue()))
        .andExpect(jsonPath("$.card.publicationId").value(card.toString()));
    mvc.perform(get(imageUrl(card, 1))).andExpect(content().bytes(png));
    mvc.perform(delete(withdrawal("card", card)).with(principal(OPERATOR)))
        .andExpect(status().isNoContent());
    mvc.perform(get(imageUrl(card, 1))).andExpect(status().isNotFound());
    assertThat(original).hasSize(1);
    assertObjectMissing(original.getFirst());
  }

  @Test
  @DisplayName("An expired slot retains the exact Administration target for replacement")
  void retainsTargetOfExpiredPublication() throws Exception {
    grant(OPERATOR, MANAGE);
    var end = NOW.plusSeconds(60);
    UUID expired = publish("banner", banner(null, end, "Perturbation temporaire"));
    when(clock.instant()).thenReturn(end);
    mvc.perform(get(PUBLISHED)).andExpect(jsonPath("$.banner").value(nullValue()));
    mvc.perform(get(SETTINGS).with(principal(OPERATOR)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.banner.publicationId").value(expired.toString()));
    mvc.perform(
            publicationRequest("banner", banner(null, null, "Remplacement non confirmé"))
                .with(principal(OPERATOR)))
        .andExpect(status().isConflict());
    assertThat(publish("banner", banner(expired, null, "Situation rétablie")))
        .isNotEqualTo(expired);
  }

  @Test
  @DisplayName("Multipart accepts seven ordered images and refuses invalid drafts before replacing")
  void validatesDraftCountsAndOriginalByteLimits() throws Exception {
    grant(OPERATOR, MANAGE);
    byte[] png = image("PNG", 0x112233);
    byte[] jpeg = image("JPEG", 0x445566);
    ObjectNode draft = card(null, null, 7);
    ObjectNode card = (ObjectNode) draft.path("card");
    card.put("textMode", "per-image");
    ((ObjectNode) card.at("/pages/0")).putObject("copy").put("title", "Stage de volley");
    card.putObject("action")
        .put("label", "Découvrir le stage")
        .put("kind", "https")
        .put("url", "https://example.invalid/stage");
    card.putObject("palette").put("footerColor", "#EAF5FF").put("actionColor", "#123456");
    UUID current = publish("card", draft, png, jpeg, png, jpeg, png, jpeg, png);
    mvc.perform(get(imageUrl(current, 2))).andExpect(content().bytes(jpeg));
    mvc.perform(get(imageUrl(current, 7))).andExpect(content().bytes(png));
    var published = snapshot();
    assertThat(published.at("/card/textMode").asString()).isEqualTo("per-image");
    assertThat(published.at("/card/pages/0/copy/title").asString()).isEqualTo("Stage de volley");
    assertThat(published.at("/card/pages/1/copy").isObject()).isFalse();
    assertThat(published.at("/card/action/url").asString())
        .isEqualTo("https://example.invalid/stage");
    assertThat(published.at("/card/palette/footerColor").asString()).isEqualTo("#EAF5FF");

    var nulText = card(current, null, 1);
    ((ObjectNode) nulText.at("/card/pages/0")).put("altText", "Stage" + (char) 0 + " de volley");
    mvc.perform(publicationRequest("card", nulText, png).with(principal(OPERATOR)))
        .andExpect(status().isBadRequest());

    var omittedTarget = card(current, null, 1);
    omittedTarget.remove("expectedPublicationId");
    mvc.perform(publicationRequest("card", omittedTarget, png).with(principal(OPERATOR)))
        .andExpect(status().isBadRequest());
    mvc.perform(publicationRequest("card", card(current, null, 0)).with(principal(OPERATOR)))
        .andExpect(status().isBadRequest());
    mvc.perform(
            publicationRequest(
                    "card", card(current, null, 8), png, png, png, png, png, png, png, png)
                .with(principal(OPERATOR)))
        .andExpect(status().isBadRequest());
    mvc.perform(
            publicationRequest("banner", banner(null, null, "Fichier interdit"), png)
                .with(principal(OPERATOR)))
        .andExpect(status().isBadRequest());
    ObjectNode invalidAction = card(current, null, 1);
    ((ObjectNode) invalidAction.path("card"))
        .putObject("action")
        .put("label", "Découvrir le stage")
        .put("kind", "https")
        .put("url", "https://example.invalid:65536/stage");
    mvc.perform(publicationRequest("card", invalidAction, png).with(principal(OPERATOR)))
        .andExpect(status().isBadRequest());
    mvc.perform(
            publicationRequest("card", card(current, null, 1), image("GIF", 0x112233))
                .with(principal(OPERATOR)))
        .andExpect(status().isUnsupportedMediaType());
    mvc.perform(
            publicationRequest("card", card(current, null, 1), Arrays.copyOf(png, 12))
                .with(principal(OPERATOR)))
        .andExpect(status().isUnprocessableContent());

    byte[] oversized = Arrays.copyOf(png, FIVE_MIB + 1);
    mvc.perform(
            publicationRequest("card", card(current, null, 1), oversized).with(principal(OPERATOR)))
        .andExpect(status().isContentTooLarge());
    byte[] atLimit = Arrays.copyOf(png, FIVE_MIB);
    mvc.perform(
            publicationRequest(
                    "card",
                    card(current, null, 6),
                    atLimit,
                    atLimit,
                    atLimit,
                    atLimit,
                    atLimit,
                    png)
                .with(principal(OPERATOR)))
        .andExpect(status().isContentTooLarge());

    assertThat(snapshot().at("/card/publicationId").asString()).isEqualTo(current.toString());
  }

  @Test
  @DisplayName("Concurrent card replacements retain only the winning publication and its artwork")
  void commitsOnlyOneCompetingReplacement() throws Exception {
    grant(OPERATOR, MANAGE);
    grant(OTHER_OPERATOR, MANAGE);
    List<PutObjectRequest> original = observeUploads(false);
    UUID current = publish("card", card(null, null, 1), image("PNG", 0x112233));
    assertThat(original).hasSize(1);
    byte[] firstImage = image("PNG", 0x445566);
    byte[] secondImage = image("JPEG", 0x778899);

    CountDownLatch uploaded = new CountDownLatch(2);
    var competingUploads = new ConcurrentHashMap<String, PutObjectRequest>();
    doAnswer(
            call -> {
              PutObjectRequest request = call.getArgument(0);
              Object result = call.callRealMethod();
              competingUploads.put(request.contentType(), request);
              // The upload follows the current-publication check and precedes the versioned write.
              uploaded.countDown();
              assertThat(uploaded.await(5, TimeUnit.SECONDS)).isTrue();
              return result;
            })
        .when(storage)
        .putObject(any(PutObjectRequest.class), any(RequestBody.class));

    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch start = new CountDownLatch(1);

    try (var workers = Executors.newFixedThreadPool(2)) {
      var first = workers.submit(() -> compete(OPERATOR, current, firstImage, ready, start));
      var second =
          workers.submit(() -> compete(OTHER_OPERATOR, current, secondImage, ready, start));
      try {
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
      } finally {
        start.countDown();
      }

      List<MvcResult> outcomes =
          List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
      assertThat(outcomes)
          .extracting(result -> result.getResponse().getStatus())
          .containsExactlyInAnyOrder(200, 409);
      assertThat(competingUploads).containsOnlyKeys("image/png", "image/jpeg");
      boolean firstWon = outcomes.getFirst().getResponse().getStatus() == 200;
      MvcResult accepted = firstWon ? outcomes.getFirst() : outcomes.getLast();
      MvcResult rejected = firstWon ? outcomes.getLast() : outcomes.getFirst();
      assertThat(
              json.readTree(rejected.getResponse().getContentAsByteArray()).path("type").asString())
          .isEqualTo(STALE_REVISION);
      UUID winner =
          UUID.fromString(
              json.readTree(accepted.getResponse().getContentAsByteArray())
                  .path("publicationId")
                  .asString());
      assertThat(snapshot().at("/card/publicationId").asString()).isEqualTo(winner.toString());
      assertObjectMissing(original.getFirst());
      assertObjectMissing(competingUploads.get(firstWon ? "image/jpeg" : "image/png"));
      mvc.perform(get(imageUrl(current, 1))).andExpect(status().isNotFound());
      mvc.perform(get(imageUrl(winner, 1)))
          .andExpect(status().isOk())
          .andExpect(content().bytes(firstWon ? firstImage : secondImage));
    }
  }

  private MvcResult compete(
      String subject, UUID current, byte[] image, CountDownLatch ready, CountDownLatch start)
      throws Exception {
    var request =
        publicationRequest("card", card(current, null, 1), image).with(principal(subject));
    ready.countDown();
    assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
    return mvc.perform(request).andReturn();
  }

  @Test
  @DisplayName("An S3 failure removes new objects and preserves the previous publication and bytes")
  void cleansUpFailedUploads() throws Exception {
    grant(OPERATOR, MANAGE);
    byte[] previous = image("PNG", 0x112233);
    byte[] replacement = image("JPEG", 0x445566);
    UUID current = publish("card", card(null, null, 1), previous);
    List<PutObjectRequest> attempted = observeUploads(true);

    mvc.perform(
            publicationRequest("card", card(current, null, 2), replacement, replacement)
                .with(principal(OPERATOR)))
        .andExpect(status().isServiceUnavailable());

    assertThat(attempted).hasSize(2);
    assertObjectMissing(attempted.getFirst());
    assertOldCard(current, previous);
  }

  @Test
  @DisplayName("A PostgreSQL rollback preserves the old slot and removes staged S3 objects")
  void cleansUpAfterDatabaseRollback() throws Exception {
    grant(OPERATOR, MANAGE);
    byte[] previous = image("PNG", 0x112233);
    byte[] replacement = image("JPEG", 0x445566);
    UUID current = publish("card", card(null, null, 1), previous);
    List<PutObjectRequest> attempted = observeUploads(false);

    try (var connection =
            DriverManager.getConnection(
                database.getJdbcUrl().replace("/postgres", "/blockout"),
                database.getUsername(),
                database.getPassword());
        var statement = connection.createStatement()) {
      statement.execute(
          "ALTER TABLE announcement_slot ADD CONSTRAINT announcement_test_reject_replacement "
              + "CHECK (format <> 'CARD' OR publication_id = '"
              + current
              + "')");
      try {
        mvc.perform(
                publicationRequest("card", card(current, null, 1), replacement)
                    .with(principal(OPERATOR)))
            .andExpect(status().is5xxServerError());
      } finally {
        statement.execute(
            "ALTER TABLE announcement_slot DROP CONSTRAINT announcement_test_reject_replacement");
      }
    }

    assertThat(attempted).hasSize(1);
    assertObjectMissing(attempted.getFirst());
    assertOldCard(current, previous);
  }

  private List<PutObjectRequest> observeUploads(boolean failSecond) {
    List<PutObjectRequest> attempted = new ArrayList<>();
    doAnswer(
            call -> {
              attempted.add(call.getArgument(0));
              if (failSecond && attempted.size() == 2) {
                throw S3Exception.builder().statusCode(503).build();
              }
              return call.callRealMethod();
            })
        .when(storage)
        .putObject(any(PutObjectRequest.class), any(RequestBody.class));
    return attempted;
  }

  private void assertObjectMissing(PutObjectRequest upload) {
    GetObjectRequest read =
        GetObjectRequest.builder().bucket(upload.bucket()).key(upload.key()).build();
    assertThatThrownBy(() -> storage.getObjectAsBytes(read)).isInstanceOf(NoSuchKeyException.class);
  }

  private void assertOldCard(UUID id, byte[] bytes) throws Exception {
    assertThat(snapshot().at("/card/publicationId").asString()).isEqualTo(id.toString());
    mvc.perform(get(imageUrl(id, 1))).andExpect(status().isOk()).andExpect(content().bytes(bytes));
  }

  private static String withdrawal(String format, UUID publication) {
    return SETTINGS + "/" + format + "/publications/" + publication;
  }
}
