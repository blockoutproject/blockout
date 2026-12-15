package com.blockout.backend.announcements.infrastructure;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** A retained image keeps its private object and identity through reorder and publication. */
@Entity
@Table(name = "announcement_image")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OrderedImageEntity {
  @Id @GeneratedValue private UUID id;

  @ManyToOne(fetch = FetchType.LAZY)
  private SharedDraftEntity draft;

  @ManyToOne(fetch = FetchType.LAZY)
  private AnnouncementEntity announcement;

  private int position;
  private String objectKey;
  private String mediaType;
  private int width;
  private int height;
  private String title;
  private String text;

  public OrderedImageEntity(String objectKey, String mediaType, int width, int height) {
    this.objectKey = objectKey;
    this.mediaType = mediaType;
    this.width = width;
    this.height = height;
  }

  public void place(int position, String title, String text) {
    this.position = position;
    this.title = title;
    this.text = text;
  }

  public void saveTo(SharedDraftEntity draft) {
    this.draft = draft;
  }

  public void publish(AnnouncementEntity publication) {
    draft = null;
    announcement = publication;
  }
}
