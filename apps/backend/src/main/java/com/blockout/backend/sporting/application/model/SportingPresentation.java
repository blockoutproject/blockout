package com.blockout.backend.sporting.application.model;

import com.blockout.backend.generated.ingestion.model.GeocodingOutcomeEnum;
import com.blockout.backend.generated.mobile.model.ContactModeEnum;
import com.blockout.backend.generated.mobile.model.LogoActionEnum;
import com.blockout.backend.sporting.application.SportingProjectionChanges.Kind;
import com.blockout.backend.sporting.application.exception.SportingValidationException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.openapitools.jackson.nullable.JsonNullable;

/** Current owner values and complete commands, independent from generated objects and entities. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SportingPresentation {
  /** Independently managed private club fields; address, city and postal code define geocoding. */
  public enum ContactField {
    ADDRESS,
    CITY,
    POSTAL_CODE,
    EMAIL,
    PHONE,
    WEBSITE
  }

  /** Current field state only; restriction prevails over every ordinary management mode. */
  public record ContactValue(
      String sourceValue, String manualValue, ContactModeEnum mode, boolean restricted) {
    /**
     * Discards restricted content at the owner boundary, including restored stored values.
     *
     * @param sourceValue current source value, erased when restricted
     * @param manualValue current manual value, erased when restricted
     * @param mode ordinary management mode
     * @param restricted whether the durable privacy restriction prevails
     */
    public ContactValue {
      if (restricted) {
        sourceValue = null;
        manualValue = null;
      }
    }

    /**
     * Resolves the currently permitted value without recovering former contacts.
     *
     * @return manual, current source or deliberate absence according to the durable mode
     */
    public String effectiveValue() {
      return switch (mode) {
        case SOURCE -> sourceValue;
        case MANUAL -> manualValue;
        case HIDDEN -> null;
      };
    }
  }

  /** Immutable current contacts and their independent source freshness/order. */
  public record Contacts(
      UUID clubId,
      Map<ContactField, ContactValue> fields,
      ObservationOrder order,
      Instant observedAt,
      Instant providerPublishedAt) {
    /**
     * Detaches current field state; no former contact value is retained.
     *
     * @param clubId persistent organization
     * @param fields all six independent current field states
     * @param order latest accepted source-page token, or null
     * @param observedAt source-page observation time, or null before acceptance
     * @param providerPublishedAt supplied publication instant, or null when unknown
     */
    public Contacts {
      fields = Map.copyOf(fields);
    }
  }

  /** Desired state of one supplied contact field; omitted fields do not become commands. */
  public record ContactEdit(ContactModeEnum mode, String value) {}

  /** Source page proposal; undefined, explicit null and usable values retain distinct meanings. */
  public record ClubObservation(
      MatchObservation.Context context,
      String sourceName,
      Map<ContactField, JsonNullable<String>> fields) {
    /**
     * Detaches supplied field presence from the HTTP request.
     *
     * @param context admitted source-page observation
     * @param sourceName usable source label, or null without a name proposal
     * @param fields independent native nullable proposals
     */
    public ClubObservation {
      fields = Map.copyOf(fields);
    }
  }

  /** Independent current names; automatic short labels use the current attributable source name. */
  public record Names(
      String sourceName,
      String effectiveName,
      String manualName,
      String effectiveShortName,
      String manualShortName) {
    /**
     * Resolves independent overrides without changing source identity or comparison labels.
     *
     * @param sourceName current attributable name, possibly unknown for a club
     * @param manualName independent full-name override, or null
     * @param manualShortName independent short-name override, or null
     * @param hasShortName whether this resource exposes short names
     * @return current effective names retaining independent automatic choices
     */
    public static Names resolve(
        String sourceName, String manualName, String manualShortName, boolean hasShortName) {
      return new Names(
          sourceName,
          manualName == null ? sourceName == null ? "" : sourceName : manualName,
          manualName,
          hasShortName ? manualShortName == null ? sourceName : manualShortName : null,
          manualShortName);
    }
  }

  /** Effective and candidate artwork references; the image's owner retains the actual bytes. */
  public record Logo(String effectiveUrl, String manualUrl, String automaticUrl) {}

  /** Detached storage locator; only a protected legacy club logo supplies a bucket. */
  public record LogoObject(String bucket, String objectKey, String mediaType, String version) {
    public boolean matches(String candidateMediaType, String candidateSha256) {
      return candidateMediaType.equals(mediaType) && candidateSha256.equals(version);
    }

    /** Legacy references are read-only even when their bucket matches the application's. */
    public String ownedKey() {
      return bucket == null ? objectKey : null;
    }
  }

  /** Detached current presentation values. */
  public record View(UUID id, Kind kind, Names names, Logo logo) {}

  /** Complete desired names and explicit manual-image action after content validation. */
  public record Edit(
      String manualName, String manualShortName, LogoActionEnum logoAction, Image image) {
    /**
     * Rejects blank customizations while assembling the complete command before a transaction.
     *
     * @param manualName independent full-name override, or null for automatic naming
     * @param manualShortName independent short override, absent for a club
     * @param logoAction explicit artwork handling, absent for a pool
     * @param image already validated replacement, or null
     */
    public Edit {
      validateName(manualName);
      validateName(manualShortName);
    }
  }

  /** Complete validated division metadata, independent from optional prepared image content. */
  public record DivisionDefinition(String name, String color, List<String> gradient) {
    /**
     * Requires the same usable name for HTTP and non-HTTP division creation.
     *
     * @param name nonblank display name
     * @param color validated primary color
     * @param gradient three validated colors, or null for derived treatment
     * @throws SportingValidationException when the name is absent or blank
     */
    public DivisionDefinition {
      requireDivisionName(name);
      gradient = gradient == null ? null : List.copyOf(gradient);
    }
  }

  /** Division presentation remains separate from its explicit activity command. */
  public record DivisionEdit(
      String name, String color, List<String> gradient, LogoActionEnum logoAction, Image image) {
    /**
     * Retains explicit null rather than converting an absent gradient into empty colors.
     *
     * @param name nonblank display name
     * @param color validated primary color
     * @param gradient three validated colors, or null for derived treatment
     * @param logoAction explicit manual-artwork handling
     * @param image already validated replacement, or null
     */
    public DivisionEdit {
      requireDivisionName(name);
      gradient = gradient == null ? null : List.copyOf(gradient);
    }
  }

  /** Current effective club point and context; technical failure has no mutation command. */
  public record Locality(
      String revision,
      String city,
      String postalCode,
      Double latitude,
      Double longitude,
      ObservationOrder order) {}

  /** A response for one exact current location context, independent from F01 attempt policy. */
  public record LocalityObservation(
      MatchObservation.Context context,
      String localityRevision,
      GeocodingOutcomeEnum outcome,
      Double latitude,
      Double longitude) {}

  /**
   * Accepted original content, copied at both boundaries so readers cannot mutate stored values.
   * Reconstructing an image from its accessors preserves equality across those defensive copies.
   */
  public record Image(byte[] bytes, String mediaType) {
    /**
     * Freezes validated original bytes.
     *
     * @param bytes content already checked for size, dimensions and actual PNG/JPEG decoding
     * @param mediaType detected content type
     */
    public Image {
      bytes = bytes.clone();
    }

    /**
     * @return a detached copy of the current original image
     */
    @Override
    public byte[] bytes() {
      return bytes.clone();
    }

    @Override
    public boolean equals(Object other) {
      return other instanceof Image image
          && Objects.equals(mediaType, image.mediaType)
          && Arrays.equals(bytes, image.bytes);
    }

    @Override
    public int hashCode() {
      return 31 * Arrays.hashCode(bytes) + Objects.hashCode(mediaType);
    }

    @Override
    public String toString() {
      return "Image[bytes=<redacted>, mediaType=" + mediaType + "]";
    }

    /**
     * Identifies repeat content without fetching the previous object.
     *
     * @return lower-case SHA-256 digest of the accepted original bytes
     */
    public String sha256() {
      try {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
      } catch (NoSuchAlgorithmException failure) {
        throw new IllegalStateException(failure);
      }
    }
  }

  /**
   * Keeps division creation and presentation changes on the same name invariant.
   *
   * @param name required division name
   * @throws SportingValidationException when the name is absent or blank
   */
  private static void requireDivisionName(String name) {
    if (name == null || name.isBlank()) {
      throw new SportingValidationException();
    }
  }

  /**
   * Preserves explicit null as automatic naming while refusing whitespace-only customizations.
   *
   * @param name independent manual name or null
   */
  private static void validateName(String name) {
    if (name != null && name.isBlank()) {
      throw new SportingValidationException();
    }
  }
}
