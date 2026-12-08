package com.blockout.backend.legal;

import com.samskivert.mustache.Mustache;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Serves the three public legal documents from the backend release. */
@RestController
@RequiredArgsConstructor
@EnableConfigurationProperties(LegalPublisherProperties.class)
public class LegalDocumentsController {
  private static final MediaType HTML_UTF8 = new MediaType("text", "html", StandardCharsets.UTF_8);
  private static final Mustache.Compiler LEGAL_TEMPLATE_COMPILER =
      Mustache.compiler().emptyStringIsFalse(true);
  private static final String MISSING_DOCUMENT =
      """
      <!DOCTYPE html>
      <html lang="fr">
        <head>
          <meta charset="UTF-8">
          <meta name="viewport" content="width=device-width, initial-scale=1">
          <title>Document indisponible</title>
        </head>
        <body>
          <main>
            <h1>Document indisponible</h1>
            <p>Ce document n’est pas disponible pour le moment. Vous pouvez réessayer plus tard.</p>
          </main>
        </body>
      </html>
      """;

  private final ResourceLoader resources;
  private final LegalPublisherProperties publisher;

  /**
   * Serves the bundled document with the publisher details applicable to that page. Each allowed
   * kind maps to a fixed classpath resource.
   *
   * @param kind one of imprint, privacy or terms, selected by the route
   * @return the public UTF-8 HTML, or a UTF-8 404 page when the resource is absent
   * @throws IOException if a legal template cannot be read
   */
  @GetMapping(value = "/legals/{kind:imprint|privacy|terms}", produces = MediaType.TEXT_HTML_VALUE)
  ResponseEntity<Resource> read(@PathVariable String kind) throws IOException {
    Resource document =
        resources.getResource(
            switch (kind) {
              case "imprint" -> "classpath:templates/legals/imprint.mustache";
              case "privacy" -> "classpath:templates/legals/privacy.mustache";
              case "terms" -> "classpath:static/legals/terms.html";
              default -> throw new IllegalArgumentException("Unsupported legal document");
            });
    if (!document.exists()) {
      return ResponseEntity.status(HttpStatus.NOT_FOUND)
          .contentType(HTML_UTF8)
          .body(new ByteArrayResource(MISSING_DOCUMENT.getBytes(StandardCharsets.UTF_8)));
    }
    if ("imprint".equals(kind) || "privacy".equals(kind)) {
      String html =
          LEGAL_TEMPLATE_COMPILER
              .compile(document.getContentAsString(StandardCharsets.UTF_8))
              .execute(publisher);
      document = new ByteArrayResource(html.getBytes(StandardCharsets.UTF_8));
    }
    return ResponseEntity.ok().contentType(HTML_UTF8).body(document);
  }
}
