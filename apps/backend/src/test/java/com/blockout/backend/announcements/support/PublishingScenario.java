package com.blockout.backend.announcements.support;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import com.blockout.backend.generated.mobile.model.AnnouncementImageRequest;
import com.blockout.backend.generated.mobile.model.AnnouncementImageResponse;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockPart;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Migrated PostgreSQL, a private in-memory bucket and two independently authorized operators. */
@SpringBootTest
@Import(PostgresTestConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public abstract class PublishingScenario {
  protected static final String BYPASS = "Blockout-Maintenance-Bypass";
  protected static final Instant NOW = Instant.parse("2026-06-10T09:00:00Z");
  private static final String ISSUER = "https://identity.example.invalid/";
  protected static final UUID OPERATOR = UUID.fromString("00000000-0000-4000-8000-000000000951");
  protected static final UUID OTHER = UUID.fromString("00000000-0000-4000-8000-000000000952");
  @Autowired protected JdbcTemplate sql;
  @MockitoBean protected Clock clock;

  @BeforeEach
  void prepareCalendar() {
    when(clock.instant()).thenReturn(NOW);
    sql.update("DELETE FROM announcement_image");
    sql.update("DELETE FROM announcement");
    sql.update(
        "UPDATE announcement_draft SET wording_mode=NULL, title=NULL, text=NULL, sponsor_name=NULL, url=NULL, action_label=NULL, start_date=NULL, end_date=NULL");
    sql.update("UPDATE access_settings SET active=FALSE WHERE id='maintenance'");
    sql.update("DELETE FROM account");
    for (UUID actor : List.of(OPERATOR, OTHER)) {
      sql.update(
          "INSERT INTO account(id,issuer,subject,username,email) VALUES (?,?,?,?,?)",
          actor,
          ISSUER,
          actor.toString(),
          actor.equals(OPERATOR) ? "First_95" : "Other_95",
          "operator@example.invalid");
      sql.update(
          "INSERT INTO account_permission(account_id,permission) VALUES (?, 'announcements.manage')",
          actor);
    }
  }

  protected static RequestPostProcessor actor(UUID id) {
    return jwt()
        .jwt(token -> token.issuer(ISSUER).subject(id.toString()).claim("azp", "mobile-test"));
  }

  protected static byte[] image(int width, int height) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", bytes);
    return bytes.toByteArray();
  }

  protected static AnnouncementImageRequest retained(AnnouncementImageResponse image) {
    return new AnnouncementImageRequest()
        .retainedImageId(image.getId())
        .title(image.getTitle())
        .text(image.getText());
  }

  protected static MockPart metadata(String json) {
    MockPart part = new MockPart("metadata", "blob", json.getBytes(StandardCharsets.UTF_8));
    part.getHeaders().setContentType(MediaType.APPLICATION_JSON);
    return part;
  }

  protected static MockPart photo(byte[] bytes) {
    MockPart part = new MockPart("images", "photo.png", bytes);
    part.getHeaders().setContentType(MediaType.IMAGE_PNG);
    return part;
  }
}
