package com.blockout.backend.announcements.support;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import com.blockout.backend.generated.mobile.model.AnnouncementImageRequest;
import com.blockout.backend.generated.mobile.model.AnnouncementImageResponse;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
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
  protected static final String ISSUER = "https://identity.example.invalid/";
  protected static final UUID OPERATOR = UUID.randomUUID();
  protected static final UUID OTHER = UUID.randomUUID();
  @Autowired protected JdbcTemplate sql;
  @MockitoBean protected Clock clock;

  @BeforeEach
  void prepareCalendar() {
    when(clock.instant()).thenReturn(NOW);
    sql.update("delete from announcement_image");
    sql.update("delete from announcement");
    sql.update(
        "update announcement_draft set wording_mode=null, title=null, text=null, sponsor_name=null, url=null, action_label=null, start_date=null, end_date=null");
    sql.update("update access_settings set active=false where id='maintenance'");
    sql.update("delete from account");
    for (UUID actor : List.of(OPERATOR, OTHER)) {
      sql.update(
          "insert into account(id,issuer,subject,username,email) values (?,?,?,?,?)",
          actor,
          ISSUER,
          actor.toString(),
          actor.equals(OPERATOR) ? "First_95" : "Other_95",
          "operator@example.invalid");
      sql.update(
          "insert into account_permission(account_id,permission) values (?, 'announcements.manage')",
          actor);
    }
  }

  protected static RequestPostProcessor actor(UUID id) {
    return jwt()
        .jwt(token -> token.issuer(ISSUER).subject(id.toString()).claim("azp", "mobile-test"));
  }

  protected static byte[] image(int width, int height) throws Exception {
    var bytes = new ByteArrayOutputStream();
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
