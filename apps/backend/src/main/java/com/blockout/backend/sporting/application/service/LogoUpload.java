package com.blockout.backend.sporting.application.service;

import com.blockout.backend.shared.image.ImageObjects.Category;
import com.blockout.backend.shared.image.ImageObjects.Change;
import com.blockout.backend.sporting.application.model.SportingPresentation.Image;
import com.blockout.backend.sporting.application.model.SportingPresentation.LogoObject;

/** One validated candidate. Only the locked owner can decide whether its content is new. */
public final class LogoUpload {
  private final Change change;
  private final Image image;
  private final String digest;
  private String key;

  public LogoUpload(Change change, Image image) {
    this.change = change;
    this.image = image;
    this.digest = image.sha256();
  }

  public void upload(Category category) {
    key = change.upload(category, image.bytes(), image.mediaType());
  }

  /**
   * Returns null when the transaction must finish without writing to allow an upload. A concurrent
   * identical publication wins reuse even when this operation has already uploaded its own copy.
   */
  public LogoObject accept(LogoObject current) {
    if (current != null && current.matches(image.mediaType(), digest)) {
      return current;
    }
    if (key == null) {
      return null;
    }
    change.replace(current == null ? null : current.ownedKey(), key);
    return new LogoObject(null, key, image.mediaType(), digest);
  }
}
