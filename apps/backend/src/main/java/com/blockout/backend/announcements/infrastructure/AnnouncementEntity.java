package com.blockout.backend.announcements.infrastructure;

import com.blockout.backend.announcements.domain.Message;
import com.blockout.backend.announcements.domain.PublicationPeriod;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Only the period determines visibility. Editorial changes never write aggregate results. */
@Entity
@Table(name = "announcement")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AnnouncementEntity implements PublicationPeriod.Overlap {
  @Id @GeneratedValue private UUID id;
  @Embedded private Message message;
  private Instant startsAt;
  private Instant endsAt;

  @OneToMany(mappedBy = "announcement")
  @OrderBy("position")
  private List<OrderedImageEntity> images;

  @Column(insertable = false, updatable = false)
  private long automaticDisplays;

  @Column(insertable = false, updatable = false)
  private long voluntaryOpenings;

  @Column(insertable = false, updatable = false)
  private long linkClicks;

  public AnnouncementEntity(Message message, PublicationPeriod period) {
    replace(message, period);
  }

  public void replace(Message message, PublicationPeriod period) {
    this.message = message;
    startsAt = period.startsAt();
    endsAt = period.endsAt();
  }

  public boolean isScheduledAt(Instant now) {
    return startsAt.isAfter(now);
  }

  public void endAt(Instant instant) {
    endsAt = instant;
  }
}
