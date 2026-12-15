package com.blockout.backend.accounts.infrastructure;

import ch.qos.logback.classic.spi.ILoggingEvent;
import java.util.Set;
import org.slf4j.event.KeyValuePair;
import org.springframework.boot.logging.structured.JsonWriterStructuredLogFormatter;

/**
 * Boot's ECS member list applies to every ordinary destination. The isolated operator file accepts
 * only the cleanup owner's structured fields, without MDC, messages or throwables.
 */
public final class AccountCleanupLogFormatter
    extends JsonWriterStructuredLogFormatter<ILoggingEvent> {
  private static final Set<String> FIELDS =
      Set.of(
          "@timestamp",
          "operation",
          "provider",
          "outcome",
          "reason",
          "account_cleanup",
          "account_cleanup.original_account_id",
          "account_cleanup.auth0_subject",
          "account_cleanup.revenuecat_app_user_id",
          "account_cleanup.s3_bucket",
          "account_cleanup.s3_object_key");

  public AccountCleanupLogFormatter() {
    super(
        members -> {
          members.add("@timestamp", ILoggingEvent::getInstant);
          members
              .from(ILoggingEvent::getKeyValuePairs)
              .whenNotNull()
              .usingPairs(
                  (pairs, write) -> {
                    for (KeyValuePair pair : pairs) {
                      write.accept(pair.key, pair.value);
                    }
                  });
          members.applyingPathFilter(path -> !FIELDS.contains(path.toUnescapedString()));
        },
        null);
  }
}
