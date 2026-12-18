package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.exception.InvalidSourceException;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.shared.validation.HttpUrl;
import java.net.URI;

/** Qualifies source references and resolves the official read URL for admitted publications. */
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PRIVATE)
public class SourceReference {

  static Target forRead(Target target) {
    return target.provider() == null
        ? target
        : CompetitionPolicy.forProvider(target.provider()).forRead(target);
  }

  /**
   * Validates a credential-free HTTP candidate; qualification still belongs to the collector.
   *
   * @param uri submitted reference
   * @param qualified whether collector provenance additionally forbids a fragment
   */
  static void requireUrl(URI uri, boolean qualified) {
    if (!HttpUrl.isValid(uri) || (qualified && uri.getFragment() != null)) {
      throw new InvalidSourceException();
    }
  }
}
