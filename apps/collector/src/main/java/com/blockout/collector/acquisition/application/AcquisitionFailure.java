package com.blockout.collector.acquisition.application;

import com.blockout.collector.acquisition.lnv.LnvAcquisitionException;
import java.io.UncheckedIOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.apache.hc.client5.http.HttpResponseException;

/** Safe reasons and categories for provider reads and collector exchanges. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class AcquisitionFailure {
  private static final int NOTATION_LIMIT = 5;

  /** Keeps the first acquisition cause and a bounded sample of distinct notations for operators. */
  static String calendarReason(List<SportingObservation.Failure> failures) {
    if (failures.isEmpty()) {
      return null;
    }
    String first = failures.getFirst().reasonType().toString();
    Set<String> tokens = new LinkedHashSet<>();
    for (SportingObservation.Failure failure : failures) {
      if (failure.unknownNotation() == null) {
        continue;
      }
      String token = failure.unknownNotation().getValue();
      if (tokens.size() == NOTATION_LIMIT && !tokens.contains(token)) {
        tokens.add("...");
        break;
      }
      tokens.add(token);
    }
    return tokens.isEmpty()
        ? first
        : first + " (unknown notation " + String.join(", ", tokens) + ")";
  }

  /**
   * Classifies transport failures separately from unsupported content.
   *
   * @param failure absorbed acquisition failure; source bodies/messages are never inspected
   * @return finite technical or structural URI used by current backend evidence
   */
  public static URI reasonType(RuntimeException failure) {
    Throwable cause = unwrap(failure);
    String category;
    if (cause instanceof FfvbAcquisitionException ffvb) {
      category =
          switch (ffvb.getKind()) {
            case STRUCTURE -> "structure";
            case UNSUPPORTED_CALENDAR_FORMAT -> "ffvb-unsupported-calendar-format";
            case TRANSPORT -> "technical";
          };
    } else {
      category =
          cause instanceof LnvAcquisitionException || cause instanceof IllegalArgumentException
              ? "structure"
              : "technical";
    }
    return URI.create("urn:blockout:acquisition:" + category);
  }

  /** Safe observed reason, or null when the parser or transport supplies no factual explanation. */
  public static String reason(RuntimeException failure) {
    return factualReason(unwrap(failure));
  }

  /** Adds a safe type or exchange category when a factual provider reason is unavailable. */
  public static String diagnostic(RuntimeException failure) {
    Throwable cause = unwrap(failure);
    String reason = factualReason(cause);
    if (reason != null) {
      return reason;
    }
    if (cause instanceof CollectionBackendFailure backend) {
      return "Backend " + backend.getKind();
    }
    return cause.getClass().getSimpleName();
  }

  private static Throwable unwrap(RuntimeException failure) {
    return failure instanceof UncheckedIOException io ? io.getCause() : failure;
  }

  private static String factualReason(Throwable cause) {
    if (cause instanceof FfvbAcquisitionException || cause instanceof LnvAcquisitionException) {
      return cause.getMessage();
    }
    if (cause instanceof HttpResponseException response) {
      return "Provider HTTP " + response.getStatusCode();
    }
    if (cause instanceof SocketTimeoutException) {
      return "Provider read timed out";
    }
    return null;
  }
}
