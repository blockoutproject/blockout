package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.exception.InvalidSourceException;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import java.net.URI;
import java.net.URISyntaxException;
import org.apache.hc.core5.net.URIBuilder;

/** Qualifies source references and resolves the official read URL for admitted publications. */
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PRIVATE)
public class SourceReference {

  /**
   * Serves the complete FFVB URL without rewriting the retained target or its cadence reference.
   *
   * @param target original frozen target
   * @return target with the qualified read URL
   */
  static Target forRead(Target target) {
    if (target.provider() == CollectionProviderEnum.FFVB
        && (target.kind() == CollectionTargetKindEnum.CALENDAR
            || target.kind() == CollectionTargetKindEnum.STANDINGS)) {
      String url = ffvbPublication(target.url()).toString();
      if (!url.equals(target.url())) {
        return target.toBuilder().url(url).build();
      }
    }
    return target;
  }

  /**
   * Uses the same publication URI for reservation and for the collector's complete read.
   *
   * @param url retained FFVB calendar or standings reference
   * @return complete publication URI with the same source context
   */
  static URI ffvbPublication(String url) {
    try {
      return new URIBuilder(url).setParameter("calend", "COMPLET").build();
    } catch (URISyntaxException invalidUrl) {
      throw CollectionConflictException.invalidContext();
    }
  }

  /**
   * Validates a credential-free HTTP candidate; qualification still belongs to the collector.
   *
   * @param uri submitted reference
   * @param qualified whether collector provenance additionally forbids a fragment
   */
  static void requireUrl(URI uri, boolean qualified) {
    if (uri == null
        || uri.getHost() == null
        || uri.getUserInfo() != null
        || (qualified && uri.getFragment() != null)
        || !("https".equalsIgnoreCase(uri.getScheme())
            || "http".equalsIgnoreCase(uri.getScheme()))) {
      throw new InvalidSourceException();
    }
  }
}
