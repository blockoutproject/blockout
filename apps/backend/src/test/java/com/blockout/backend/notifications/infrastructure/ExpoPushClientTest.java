package com.blockout.backend.notifications.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.blockout.backend.notifications.application.PushProvider.Message;
import com.blockout.backend.notifications.application.PushProvider.Outcome;
import com.blockout.backend.notifications.application.PushProvider.Status;
import com.blockout.backend.notifications.application.PushSubscriptionStore.Target;
import com.blockout.backend.notifications.domain.NotificationMessage;
import com.niamedtech.expo.exposerversdk.ExpoPushNotificationClient;
import com.niamedtech.expo.exposerversdk.exception.ErrorResponseException;
import com.niamedtech.expo.exposerversdk.response.TicketResponse.Ticket;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

/** Real generated SDK mapping with controlled SDK I/O; native HTTP is qualified separately. */
@DisplayName("Expo Java SDK adapter")
class ExpoPushClientTest {
  private static final UUID SUBSCRIPTION_ID =
      UUID.fromString("00000000-0000-4000-8000-000000002811");
  private static final UUID OWNER = UUID.fromString("00000000-0000-4000-8000-000000002812");
  private static final UUID NOTIFICATION_ID =
      UUID.fromString("00000000-0000-4000-8000-000000002813");
  private static final UUID MATCH_ID = UUID.fromString("00000000-0000-4000-8000-000000002814");
  private final ExpoPushNotificationClient sdk = mock(ExpoPushNotificationClient.class);
  private final ExpoPushClient client =
      new ExpoPushClient(sdk, Mappers.getMapper(ExpoPushMapper.class));
  private final Message message =
      new Message(
          new Target(SUBSCRIPTION_ID, 3, "ExponentPushToken[synthetic]"),
          OWNER,
          NOTIFICATION_ID,
          MATCH_ID,
          new NotificationMessage("Sport", "Faits actuels"));

  @Test
  @DisplayName("Refuses batch limits before invoking the SDK")
  void refusesOversizedBatch() {
    // Given
    List<Message> messages = Collections.nCopies(101, message);
    List<String> tickets = Collections.nCopies(1001, "ticket");

    // When / Then
    assertThatThrownBy(() -> client.send(messages)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> client.receipts(tickets)).isInstanceOf(IllegalArgumentException.class);
    verifyNoInteractions(sdk);
  }

  @Test
  @DisplayName("Maps the SDK parsed refusal without another SDK attempt")
  void refusesHttpError() throws Exception {
    // Given
    when(sdk.sendPushNotifications(any()))
        .thenThrow(
            new IOException(new ErrorResponseException(429, "controlled refusal", List.of())));

    // When
    Outcome outcome = client.send(List.of(message)).getFirst();

    // Then
    assertThat(outcome.status()).isEqualTo(Status.REJECTED);
    verify(sdk).sendPushNotifications(any());
  }

  @Test
  @DisplayName("A typed refusal of the lookup leaves every delivery outcome unknown")
  void refusesReceiptLookup() throws Exception {
    // Given
    List<String> ids = List.of("first", "second");
    when(sdk.getPushNotificationReceipts(ids))
        .thenThrow(
            new IOException(new ErrorResponseException(429, "controlled refusal", List.of())));

    // When
    Map<String, Outcome> outcomes = client.receipts(ids);

    // Then
    assertThat(outcomes).containsOnlyKeys(ids);
    assertThat(outcomes.values()).extracting(Outcome::status).containsOnly(Status.UNKNOWN);
    verify(sdk).getPushNotificationReceipts(ids);
  }

  @Test
  @DisplayName("A timeout remains uncertain and does not cause another SDK call")
  void keepsTimeoutUncertain() throws Exception {
    // Given
    when(sdk.sendPushNotifications(any()))
        .thenThrow(new java.net.SocketTimeoutException("controlled"));

    // When
    Outcome outcome = client.send(List.of(message)).getFirst();

    // Then
    assertThat(outcome.status()).isEqualTo(Status.UNKNOWN);
    verify(sdk).sendPushNotifications(any());
  }

  @Test
  @DisplayName("Keeps incomplete SDK tickets in their original request positions")
  void preservesMissingTicket() throws Exception {
    // Given
    Ticket invalid = new Ticket();
    invalid.setStatus(com.niamedtech.expo.exposerversdk.response.Status.ERROR);
    Ticket.Details details = new Ticket.Details();
    details.setError(Ticket.Error.DEVICE_NOT_REGISTERED);
    invalid.setDetails(details);
    when(sdk.sendPushNotifications(any())).thenReturn(List.of(invalid));

    // When
    List<Outcome> outcomes = client.send(List.of(message, message));

    // Then
    assertThat(outcomes)
        .extracting(Outcome::status)
        .containsExactly(Status.DEVICE_NOT_REGISTERED, Status.UNKNOWN);
  }

  @Test
  @DisplayName(
      "An SDK decoding failure loses only receipt evidence without parsing private messages")
  void keepsFailedReceiptUnknown() throws Exception {
    // Given
    when(sdk.getPushNotificationReceipts(any()))
        .thenThrow(new IOException("private provider text"));

    // When
    Map<String, Outcome> outcomes = client.receipts(List.of("ticket"));

    // Then
    assertThat(outcomes.get("ticket").status()).isEqualTo(Status.UNKNOWN);
    verify(sdk).getPushNotificationReceipts(List.of("ticket"));
  }
}
