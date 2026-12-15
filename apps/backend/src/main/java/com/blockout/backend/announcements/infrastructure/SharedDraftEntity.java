package com.blockout.backend.announcements.infrastructure;

import com.blockout.backend.announcements.domain.Message;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** The permanent slot also serializes editorial writes when the calendar is empty. */
@Entity
@Table(name = "announcement_draft")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SharedDraftEntity {
  @Id private int id;
  @Embedded private Message message;
  private LocalDate startDate;
  private LocalDate endDate;

  public void replace(Message message, LocalDate startDate, LocalDate endDate) {
    this.message = message;
    this.startDate = startDate;
    this.endDate = endDate;
  }

  public void clear() {
    replace(null, null, null);
  }
}
