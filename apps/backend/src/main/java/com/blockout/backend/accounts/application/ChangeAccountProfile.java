package com.blockout.backend.accounts.application;

import com.blockout.backend.accounts.application.AccountStore.PhotoReference;
import com.blockout.backend.accounts.application.exception.AccountNotFoundException;
import com.blockout.backend.accounts.application.exception.InvalidProfileChangeException;
import com.blockout.backend.accounts.application.exception.UsernameUnavailableException;
import com.blockout.backend.accounts.domain.AccountUsername;
import com.blockout.backend.generated.mobile.model.ProfilePhotoActionEnum;
import com.blockout.backend.shared.image.ImageObjects;
import com.blockout.backend.shared.image.ImageObjects.Category;
import com.blockout.backend.shared.validation.TextTrimming;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Applies supplied profile fields under the original account row lock. */
@Service
@RequiredArgsConstructor
public class ChangeAccountProfile {
  private final AccountStore accounts;
  private final AccountAccess access;
  private final ReadAccount reads;
  private final ImageObjects images;
  private final TransactionTemplate transactions;

  /**
   * Checks ownership before upload, then rechecks the original under lock. Only the locked
   * association can identify the object displaced by this save, including a concurrent edit.
   *
   * @param issuer validated caller issuer
   * @param subject validated caller subject
   * @param id original business UUID
   * @param username supplied username, or null to preserve it
   * @param photoAction exact contract intent, or null to preserve the photo
   * @param photo accepted original image bytes for replacement only
   * @return complete accepted original account
   * @throws InvalidProfileChangeException for invalid supplied fields or photo intent
   * @throws AccountNotFoundException when the original account is absent or belongs to another
   *     owner
   * @throws UsernameUnavailableException when another account holds the supplied username
   */
  @Transactional(propagation = Propagation.NEVER)
  public ReadAccount.View change(
      String issuer,
      String subject,
      UUID id,
      String username,
      ProfilePhotoActionEnum photoAction,
      ProfilePhoto photo) {
    String normalized = TextTrimming.trim(username);
    if ((normalized == null && photoAction == null)
        || (normalized != null && !normalized.matches(AccountUsername.FORMAT))) {
      throw new InvalidProfileChangeException();
    }
    ProfilePhoto.requireConsistentIntent(photoAction, photo != null);
    if (photo != null && access.currentId(issuer, subject).filter(id::equals).isEmpty()) {
      throw new AccountNotFoundException();
    }
    try (ImageObjects.Change change = images.change()) {
      PhotoReference replacement =
          photo == null
              ? null
              : new PhotoReference(
                  change.upload(Category.PROFILES, photo.bytes(), photo.mediaType()),
                  photo.mediaType());
      return transactions.execute(
          status -> {
            access.lockOwnedOriginal(issuer, subject, id);
            String previous = accounts.changeProfile(id, normalized, photoAction, replacement);
            if (photoAction != null) {
              change.replace(previous, replacement == null ? null : replacement.photoKey());
            }
            return reads.original(issuer, subject, id);
          });
    }
  }
}
