package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionMetrics;
import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient.Attempt;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.apache.hc.client5.http.utils.DateUtils;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpHeaders;
import org.apache.hc.core5.http.HttpResponse;
import org.jspecify.annotations.Nullable;

/** One authorized transfer. Only the reader interprets access restrictions and redirects. */
@Accessors(fluent = true)
final class FfvbExchange {
  private final Attempt request;
  private final int redirectsLeft;
  @Getter private @Nullable FfvbExchange next;
  private int status;
  @Getter private @Nullable Instant retryAfter;

  FfvbExchange(Attempt request, int redirectsLeft) {
    this.request = request;
    this.redirectsLeft = redirectsLeft;
  }

  @Nullable Instant startedAt() {
    return request.startedAt();
  }

  boolean redirected() {
    return next != null;
  }

  /** No arbitrary timeout can lift an indefinite access restriction. */
  boolean review() {
    return switch (status) {
      case 401, 403, 503 -> true;
      case 429 -> retryAfter == null;
      default -> status >= 300 && status < 400 && !redirected();
    };
  }

  @Nullable ProviderResponse send(MeterRegistry meters, Clock clock) {
    Duration limit = Duration.ofSeconds("export".equals(request.operation()) ? 40 : 15);
    return request.send(
        limit,
        response -> {
          Instant receivedAt = clock.instant();
          status = response.getCode();
          if (redirectsLeft > 0 && status >= 300 && status < 400) {
            Attempt destination = request.redirect(response);
            if (destination != null) {
              next = new FfvbExchange(destination, redirectsLeft - 1);
            }
          }
          if (status == 429 || review()) {
            retryAfter = latestInstruction(response, receivedAt);
            if (status == 429) {
              CollectionMetrics.record(
                  () -> meters.counter("collection.ffvb.throttled").increment());
            }
          }
          return redirected();
        });
  }

  /** Check each independent header, retaining commas in RFC dates. */
  private static @Nullable Instant latestInstruction(HttpResponse response, Instant now) {
    Instant latest = null;
    for (Header header : response.getHeaders(HttpHeaders.RETRY_AFTER)) {
      String value = header.getValue();
      if (value == null || value.isBlank()) {
        continue;
      }
      Instant bound;
      try {
        String delay = value.trim();
        bound =
            delay.matches("[0-9]+")
                ? now.plusSeconds(Long.parseLong(delay))
                : DateUtils.parseStandardDate(delay);
      } catch (NumberFormatException | ArithmeticException | DateTimeException invalid) {
        continue;
      }
      if (bound != null && bound.isAfter(now) && (latest == null || bound.isAfter(latest))) {
        latest = bound;
      }
    }
    return latest;
  }
}
