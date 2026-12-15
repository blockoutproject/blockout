package com.blockout.backend.sporting.application.service;

import com.blockout.backend.access.application.ActionAuthorization;
import com.blockout.backend.access.application.CurrentPermissions;
import com.blockout.backend.access.domain.Permission;
import com.blockout.backend.generated.mobile.model.LogoActionEnum;
import com.blockout.backend.shared.image.ImageObjects;
import com.blockout.backend.shared.image.ImageObjects.Category;
import com.blockout.backend.shared.image.ImageObjects.Change;
import com.blockout.backend.sporting.application.SportingProjectionChanges.Kind;
import com.blockout.backend.sporting.application.exception.SportingResourceNotFoundException;
import com.blockout.backend.sporting.application.model.SportingPresentation;
import com.blockout.backend.sporting.application.model.SportingPresentation.Image;
import com.blockout.backend.sporting.application.model.SportingPresentation.LogoObject;
import com.blockout.backend.sporting.application.model.SportingViews.DivisionDetail;
import com.blockout.backend.sporting.application.port.SportingStore;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

/** Atomic manual presentation commands, with current grants after sporting roots. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class ChangeSportingPresentation {
  private final SportingStore store;
  private final CurrentPermissions permissions;
  private final ActionAuthorization authorization;
  private final ImageObjects objects;
  private final TransactionTemplate transactions;

  /**
   * Commits complete validated names and optional image under the sporting root and account locks.
   *
   * @param accountId original account, rechecked after resource locking
   * @param kind club, team or pool
   * @param id stable resource
   * @param edit complete desired metadata and already decoded image
   * @return current accepted state
   */
  public SportingPresentation.View set(
      UUID accountId, Kind kind, UUID id, SportingPresentation.Edit edit) {
    return save(
        accountId,
        kind,
        id,
        edit.logoAction(),
        edit.image(),
        logo -> store.savePresentation(kind, id, edit.manualName(), edit.manualShortName(), logo));
  }

  /**
   * Changes only division presentation, preserving its current explicit activity.
   *
   * @param accountId current operator
   * @param id stable division
   * @param edit complete desired name/colors and validated optional image
   * @return current division state after atomic uniqueness checking
   */
  public DivisionDetail setDivision(
      UUID accountId, UUID id, SportingPresentation.DivisionEdit edit) {
    return save(
        accountId,
        Kind.DIVISION,
        id,
        edit.logoAction(),
        edit.image(),
        logo ->
            store.saveDivisionPresentation(id, edit.name(), edit.color(), edit.gradient(), logo));
  }

  /**
   * An identical replacement can commit immediately. For different content the first transaction
   * ends without writing. After upload, resolve the current manual object again under the same
   * locks so a concurrent edit can neither leak its replacement nor retire inherited artwork.
   */
  private <T> T save(
      UUID accountId,
      Kind kind,
      UUID id,
      LogoActionEnum action,
      Image image,
      Function<LogoObject, T> write) {
    permissions.requireForRead(accountId, Permission.MANAGE_SPORTING_PRESENTATION);
    try (Change change = objects.change()) {
      LogoUpload upload = action == LogoActionEnum.REPLACE ? new LogoUpload(change, image) : null;
      TransactionCallback<T> accept =
          status -> {
            authorize(accountId, kind, id);
            LogoObject current = store.manualLogo(kind, id).orElse(null);
            if (upload != null) {
              LogoObject logo = upload.accept(current);
              return logo == null ? null : write.apply(logo);
            }
            if (action == LogoActionEnum.AUTOMATIC && current != null) {
              change.replace(current.ownedKey(), null);
              return write.apply(null);
            }
            return write.apply(current);
          };
      T accepted = transactions.execute(accept);
      if (accepted != null) {
        return accepted;
      }
      Category category =
          switch (kind) {
            case CLUB -> Category.CLUBS;
            case TEAM -> Category.TEAMS;
            case DIVISION -> Category.DIVISIONS;
            default -> throw new IllegalArgumentException("Unsupported logo owner");
          };
      upload.upload(category);
      return transactions.execute(accept);
    }
  }

  private void authorize(UUID accountId, Kind kind, UUID id) {
    if (kind == Kind.DIVISION) {
      store.lockDivision(id).orElseThrow(SportingResourceNotFoundException::new);
    } else {
      store.lockPresentation(kind, id);
    }
    authorization.require(accountId, Permission.MANAGE_SPORTING_PRESENTATION);
  }
}
