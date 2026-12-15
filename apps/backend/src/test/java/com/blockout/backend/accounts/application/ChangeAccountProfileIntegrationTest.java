package com.blockout.backend.accounts.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockout.backend.access.application.MaintenanceAdmission;
import com.blockout.backend.accounts.application.exception.AccountNotFoundException;
import com.blockout.backend.accounts.application.exception.InvalidProfileChangeException;
import com.blockout.backend.accounts.application.exception.UsernameUnavailableException;
import com.blockout.backend.accounts.domain.Account;
import com.blockout.backend.accounts.infrastructure.ProfilePhotoProcessor;
import com.blockout.backend.generated.mobile.model.ProfilePhotoActionEnum;
import com.blockout.backend.shared.image.ImageObjects;
import com.blockout.backend.testsupport.InMemoryS3;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import com.blockout.backend.testsupport.PostgresTestDatabase;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockPart;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/**
 * Real PostgreSQL locks/constraints and transaction commits, with synthetic identity/provider data.
 */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Atomic original-account profile transactions")
@Import(PostgresTestConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ChangeAccountProfileIntegrationTest {
  private static final String ISSUER = "https://identity.example.invalid/";
  // Storage fixtures exercise transaction semantics; ImageIO content has its own processor suite.
  private static final ProfilePhoto PHOTO = new ProfilePhoto(new byte[] {1, 2, 3}, "image/png");
  @Autowired private ChangeAccountProfile changes;
  @Autowired private EraseAccount erasure;
  @MockitoBean private AccountCleanup.Auth0 auth0;
  @MockitoBean private AccountCleanup.RevenueCat revenueCat;
  @MockitoSpyBean private AccountStore accounts;
  @Autowired private ReadAccount reads;
  @Autowired private ImageObjects images;
  @MockitoSpyBean private InMemoryS3 storage;
  @Autowired private EstablishAccount establishment;
  @MockitoBean private PrincipalReader provider;
  @Autowired private JdbcTemplate sql;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private MockMvc mvc;
  @MockitoBean private MaintenanceAdmission admission;
  @MockitoSpyBean private ProfilePhotoProcessor photos;
  private TransactionTemplate transaction;
  private UUID id;

  /** Creates the scenario's original lifecycle through its real persistence port. */
  @BeforeEach
  void prepare() {
    sql.update("DELETE FROM account");
    transaction = new TransactionTemplate(transactions);
    id =
        transaction.execute(
            status -> accounts.create(ISSUER, "auth0|one", "Original", "one@example.invalid").id());
  }

  private RequestPostProcessor asOriginalAccount() {
    return jwt()
        .jwt(token -> token.issuer(ISSUER).subject("auth0|one").claim("azp", "mobile-test"))
        .authorities(new SimpleGrantedAuthority("SCOPE_openid"));
  }

  @Test
  @DisplayName("Saves the profile while replacing a photo from the previous key layout")
  void savesProfileAtomically() throws Exception {
    // Given
    byte[] original = {4, 5};
    String originalKey = storage.putImage(original, "image/jpeg");
    sql.update(
        "UPDATE account SET photo_key = ?, photo_media_type = 'image/jpeg' WHERE id = ?",
        originalKey,
        id);
    mvc.perform(get("/accounts/{id}/photo", id).with(asOriginalAccount()))
        .andExpect(status().isOk())
        .andExpect(content().bytes(original));
    when(provider.readEmail(ISSUER, "auth0|one")).thenReturn("updated@example.invalid");

    // When
    ReadAccount.View saved =
        changes.change(
            ISSUER, "auth0|one", id, "  Chosen_name  ", ProfilePhotoActionEnum.REPLACE, PHOTO);
    Account loggedIn = establishment.establish(ISSUER, "auth0|one").view().account();

    // Then
    assertThat(saved.account().username()).isEqualTo("Chosen_name");
    assertThat(saved.hasPhoto()).isTrue();
    assertThat(loggedIn.username()).isEqualTo("Chosen_name");
    assertThat(originalKey).startsWith("images/");
    assertThat(sql.queryForObject("SELECT photo_key FROM account WHERE id = ?", String.class, id))
        .startsWith("images/profiles/");
    assertThat(reads.photo(ISSUER, "auth0|one", id).bytes()).isEqualTo(PHOTO.bytes());
    assertThatThrownBy(() -> images.read(originalKey))
        .hasRootCauseInstanceOf(NoSuchKeyException.class);
  }

  @Test
  @DisplayName("Keeps an inherited photo untouched when the holder edits only their username")
  void keepsOmittedPhoto() {
    // Given
    String original = storage.putImage(PHOTO.bytes(), PHOTO.mediaType());
    sql.update(
        "UPDATE account SET photo_key = ?, photo_media_type = ? WHERE id = ?",
        original,
        PHOTO.mediaType(),
        id);

    // When
    ReadAccount.View saved = changes.change(ISSUER, "auth0|one", id, "Renamed", null, null);

    // Then
    assertThat(saved.hasPhoto()).isTrue();
    assertThat(sql.queryForObject("SELECT photo_key FROM account WHERE id = ?", String.class, id))
        .isEqualTo(original);
    assertThat(reads.photo(ISSUER, "auth0|one", id).bytes()).isEqualTo(PHOTO.bytes());
  }

  @Test
  @DisplayName("Rolls back replacement when a case-insensitive username is unavailable")
  void refusesCollisionAtomically() {
    // Given
    transaction.executeWithoutResult(
        status -> accounts.create(ISSUER, "auth0|other", "TAKEN", "other@example.invalid"));
    changes.change(ISSUER, "auth0|one", id, null, ProfilePhotoActionEnum.REPLACE, PHOTO);
    ProfilePhoto replacement = new ProfilePhoto(new byte[] {4, 5}, "image/jpeg");

    // When / Then
    assertThatThrownBy(
            () ->
                changes.change(
                    ISSUER, "auth0|one", id, "taken", ProfilePhotoActionEnum.REPLACE, replacement))
        .isInstanceOf(UsernameUnavailableException.class);
    assertThat(accounts.findById(id).orElseThrow().username()).isEqualTo("Original");
    assertThat(reads.photo(ISSUER, "auth0|one", id).bytes()).isEqualTo(PHOTO.bytes());
    ArgumentCaptor<PutObjectRequest> uploads = ArgumentCaptor.forClass(PutObjectRequest.class);
    verify(storage, times(2)).putObject(uploads.capture(), any(RequestBody.class));
    assertThatThrownBy(() -> images.read(uploads.getValue().key()))
        .hasRootCauseInstanceOf(NoSuchKeyException.class);
  }

  @Test
  @DisplayName("Preserves the previous profile after a lost upload acknowledgment")
  void rollsBackWhenUploadResponseIsLost() {
    // Given
    changes.change(ISSUER, "auth0|one", id, null, ProfilePhotoActionEnum.REPLACE, PHOTO);
    ProfilePhoto replacement = new ProfilePhoto(new byte[] {4, 5}, "image/jpeg");
    AtomicReference<PutObjectRequest> uploaded = new AtomicReference<>();
    doAnswer(
            invocation -> {
              invocation.callRealMethod();
              uploaded.set(invocation.getArgument(0));
              throw SdkClientException.create("synthetic lost upload response");
            })
        .when(storage)
        .putObject(
            argThat(
                (PutObjectRequest request) ->
                    replacement.mediaType().equals(request.contentType())),
            any(RequestBody.class));

    // When / Then
    assertThatThrownBy(
            () ->
                changes.change(
                    ISSUER,
                    "auth0|one",
                    id,
                    "Replacement",
                    ProfilePhotoActionEnum.REPLACE,
                    replacement))
        .isInstanceOf(DataAccessResourceFailureException.class);
    assertThat(reads.original(ISSUER, "auth0|one", id).account().username()).isEqualTo("Original");
    assertThat(reads.photo(ISSUER, "auth0|one", id).bytes()).isEqualTo(PHOTO.bytes());
    assertThat(uploaded.get()).isNotNull();
    assertThatThrownBy(() -> images.read(uploaded.get().key()))
        .hasRootCauseInstanceOf(NoSuchKeyException.class);
  }

  @Test
  @DisplayName("Refuses an invalid username without removing the previous photo")
  void refusesInvalidFieldAtomically() {
    // Given
    changes.change(ISSUER, "auth0|one", id, null, ProfilePhotoActionEnum.REPLACE, PHOTO);

    // When / Then
    assertThatThrownBy(
            () ->
                changes.change(ISSUER, "auth0|one", id, "ab", ProfilePhotoActionEnum.REMOVE, null))
        .isInstanceOf(InvalidProfileChangeException.class);
    assertThat(reads.original(ISSUER, "auth0|one", id).hasPhoto()).isTrue();
  }

  @Test
  @DisplayName("Removes the photo association only on explicit removal")
  void removesPhotoExplicitly() {
    // Given
    changes.change(ISSUER, "auth0|one", id, null, ProfilePhotoActionEnum.REPLACE, PHOTO);
    String originalKey =
        sql.queryForObject("SELECT photo_key FROM account WHERE id = ?", String.class, id);

    // When
    changes.change(ISSUER, "auth0|one", id, "Original", ProfilePhotoActionEnum.REMOVE, null);

    // Then
    assertThat(
            sql.queryForMap("SELECT photo_key, photo_media_type FROM account WHERE id = ?", id)
                .values())
        .containsOnlyNulls();
    assertThat(reads.original(ISSUER, "auth0|one", id).hasPhoto()).isFalse();
    assertThatThrownBy(() -> images.read(originalKey))
        .hasRootCauseInstanceOf(NoSuchKeyException.class);
  }

  @Test
  @DisplayName("Refuses a foreign account before uploading a photo")
  void refusesForeignUpload() {
    // When / Then
    assertThatThrownBy(
            () ->
                changes.change(
                    ISSUER, "auth0|other", id, null, ProfilePhotoActionEnum.REPLACE, PHOTO))
        .isInstanceOf(AccountNotFoundException.class);
    verify(storage, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("A concurrent save commits during upload and only supplied fields supersede it")
  void preservesOmittedConcurrentFields(boolean sameField) throws Exception {
    // Given
    CompletableFuture<String> uploaded = new CompletableFuture<>();
    CompletableFuture<Void> acknowledge = new CompletableFuture<>();
    doAnswer(
            invocation -> {
              Object response = invocation.callRealMethod();
              uploaded.complete(invocation.<PutObjectRequest>getArgument(0).key());
              acknowledge.get(10, TimeUnit.SECONDS);
              return response;
            })
        .when(storage)
        .putObject(
            argThat((PutObjectRequest request) -> PHOTO.mediaType().equals(request.contentType())),
            any(RequestBody.class));
    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      Future<ReadAccount.View> saving =
          worker.submit(
              () ->
                  changes.change(
                      ISSUER,
                      "auth0|one",
                      id,
                      sameField ? "Last_name" : null,
                      ProfilePhotoActionEnum.REPLACE,
                      PHOTO));

      // When
      String key = uploaded.get(10, TimeUnit.SECONDS);
      String intermediateKey;
      try {
        ProfilePhoto intermediate = new ProfilePhoto(new byte[] {4}, "image/jpeg");
        changes.change(
            ISSUER, "auth0|one", id, "First_name", ProfilePhotoActionEnum.REPLACE, intermediate);
        intermediateKey =
            sql.queryForObject("SELECT photo_key FROM account WHERE id = ?", String.class, id);
        assertThat(reads.photo(ISSUER, "auth0|one", id).bytes()).isEqualTo(intermediate.bytes());
      } finally {
        acknowledge.complete(null);
      }
      ReadAccount.View accepted = saving.get(15, TimeUnit.SECONDS);

      // Then
      assertThat(accepted.account().username()).isEqualTo(sameField ? "Last_name" : "First_name");
      assertThat(accepted.hasPhoto()).isTrue();
      assertThat(sql.queryForObject("SELECT photo_key FROM account WHERE id = ?", String.class, id))
          .isEqualTo(key);
      assertThat(reads.photo(ISSUER, "auth0|one", id).bytes()).isEqualTo(PHOTO.bytes());
      assertThatThrownBy(() -> images.read(intermediateKey))
          .hasRootCauseInstanceOf(NoSuchKeyException.class);
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("Erases the original during PUT without affecting a new holder photo")
  void refusesDeletedOriginal(boolean recreate) {
    // Given
    when(auth0.remove(ISSUER, "auth0|one")).thenReturn(AccountCleanup.Outcome.REMOVED);
    when(revenueCat.remove(id.toString())).thenReturn(AccountCleanup.Outcome.QUEUED);
    changes.change(ISSUER, "auth0|one", id, null, ProfilePhotoActionEnum.REPLACE, PHOTO);
    ProfilePhoto returned = new ProfilePhoto(new byte[] {6, 7}, "image/jpeg");
    doAnswer(
            invocation -> {
              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
              Object response = invocation.callRealMethod();
              erasure.erase(ISSUER, "auth0|one", id);
              if (recreate) {
                Account replacement =
                    transaction.execute(
                        status ->
                            accounts.create(
                                ISSUER, "auth0|one", "Replacement", "new@example.invalid"));
                changes.change(
                    ISSUER,
                    "auth0|one",
                    replacement.id(),
                    null,
                    ProfilePhotoActionEnum.REPLACE,
                    returned);
              }
              return response;
            })
        .doCallRealMethod()
        .when(storage)
        .putObject(any(PutObjectRequest.class), any(RequestBody.class));

    // When / Then
    assertThatThrownBy(
            () ->
                changes.change(
                    ISSUER, "auth0|one", id, "Late_name", ProfilePhotoActionEnum.REPLACE, PHOTO))
        .isInstanceOf(AccountNotFoundException.class);
    assertThat(accounts.findById(id)).isEmpty();
    ArgumentCaptor<PutObjectRequest> uploads = ArgumentCaptor.forClass(PutObjectRequest.class);
    verify(storage, times(recreate ? 3 : 2)).putObject(uploads.capture(), any(RequestBody.class));
    storage.assertDiscarded(uploads.getAllValues().getFirst());
    storage.assertDiscarded(uploads.getAllValues().get(1));
    if (recreate) {
      ReadAccount.View replacement = reads.current(ISSUER, "auth0|one");
      assertThat(replacement.account().username()).isEqualTo("Replacement");
      assertThat(reads.photo(ISSUER, "auth0|one", replacement.account().id()).bytes())
          .isEqualTo(returned.bytes());
    }
  }

  @Test
  @DisplayName("Validates outside SQL and atomically retains the original rectangular image bytes")
  void preparesPhotoOutsideSql() throws Exception {
    // Given
    ByteArrayOutputStream encoded = new ByteArrayOutputStream();
    ImageIO.write(new BufferedImage(1200, 800, BufferedImage.TYPE_INT_RGB), "png", encoded);
    MockPart metadata =
        new MockPart(
            "metadata",
            "{\"username\":\"Prepared\",\"photoAction\":\"replace\"}"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    metadata.getHeaders().setContentType(MediaType.APPLICATION_JSON);
    MockPart image = new MockPart("image", "photo.png", encoded.toByteArray());
    image.getHeaders().setContentType(MediaType.IMAGE_PNG);
    doAnswer(
            call -> {
              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
              return call.callRealMethod();
            })
        .when(photos)
        .prepare(any(), any());

    // When
    mvc.perform(
            multipart(HttpMethod.PATCH, "/accounts/" + id)
                .part(metadata, image)
                .with(asOriginalAccount()))
        .andExpect(status().isOk());

    // Then
    assertThat(reads.original(ISSUER, "auth0|one", id).account().username()).isEqualTo("Prepared");
    assertThat(reads.photo(ISSUER, "auth0|one", id).bytes()).isEqualTo(encoded.toByteArray());
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("Serializes replacement and removal of the same original photo")
  void serializesPhotoChanges(boolean replaceLast) throws Exception {
    // Given
    CompletableFuture<Void> locked = new CompletableFuture<>();
    AccountStore target = AopTestUtils.getUltimateTargetObject(accounts);
    doAnswer(
            invocation -> {
              Object current = invocation.callRealMethod();
              locked.complete(null);
              int blocker = sql.queryForObject("SELECT pg_backend_pid()", Integer.class);
              PostgresTestDatabase.awaitContender(sql, blocker);
              return current;
            })
        .doCallRealMethod()
        .when(target)
        .lockById(id);
    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      Future<ReadAccount.View> first =
          worker.submit(
              () ->
                  changes.change(
                      ISSUER,
                      "auth0|one",
                      id,
                      null,
                      replaceLast ? ProfilePhotoActionEnum.REMOVE : ProfilePhotoActionEnum.REPLACE,
                      replaceLast ? null : PHOTO));
      locked.get(10, TimeUnit.SECONDS);

      // When
      ReadAccount.View accepted =
          changes.change(
              ISSUER,
              "auth0|one",
              id,
              null,
              replaceLast ? ProfilePhotoActionEnum.REPLACE : ProfilePhotoActionEnum.REMOVE,
              replaceLast ? PHOTO : null);

      // Then
      assertThat(first.get(15, TimeUnit.SECONDS).hasPhoto()).isEqualTo(!replaceLast);
      assertThat(accepted.hasPhoto()).isEqualTo(replaceLast);
      assertThat(accounts.photo(ISSUER, "auth0|one", id).isPresent()).isEqualTo(replaceLast);
      assertThat(accepted.account().username()).isEqualTo("Original");
    }
  }

  @Test
  @DisplayName("Allows at most one competing account to acquire a username regardless of case")
  void settlesConcurrentUsernameCollision() throws Exception {
    // Given
    UUID other =
        transaction.execute(
            status ->
                accounts.create(ISSUER, "auth0|other", "Other", "other@example.invalid").id());
    CyclicBarrier start = new CyclicBarrier(2);
    try (ExecutorService workers = Executors.newFixedThreadPool(2)) {
      List<Future<ReadAccount.View>> results =
          List.of(
              workers.submit(
                  () -> {
                    start.await(10, TimeUnit.SECONDS);
                    return changes.change(
                        ISSUER, "auth0|one", id, "Shared", ProfilePhotoActionEnum.REPLACE, PHOTO);
                  }),
              workers.submit(
                  () -> {
                    start.await(10, TimeUnit.SECONDS);
                    return changes.change(
                        ISSUER,
                        "auth0|other",
                        other,
                        "SHARED",
                        ProfilePhotoActionEnum.REPLACE,
                        PHOTO);
                  }));

      // When
      int winners = 0;
      for (Future<ReadAccount.View> result : results) {
        try {
          result.get(15, TimeUnit.SECONDS);
          winners++;
        } catch (ExecutionException refusal) {
          assertThat(refusal.getCause()).isInstanceOf(UsernameUnavailableException.class);
        }
      }

      // Then
      assertThat(winners).isEqualTo(1);
      assertThat(
              sql.queryForObject(
                  "SELECT COUNT(*) FROM account WHERE LOWER(username) = 'shared' AND photo_key IS NOT NULL",
                  Long.class))
          .isEqualTo(1L);
      assertThat(
              sql.queryForObject(
                  "SELECT COUNT(*) FROM account WHERE LOWER(username) <> 'shared' AND photo_key IS NULL",
                  Long.class))
          .isEqualTo(1L);
    }
  }
}
