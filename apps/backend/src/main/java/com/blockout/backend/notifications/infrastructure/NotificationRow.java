package com.blockout.backend.notifications.infrastructure;

import com.blockout.backend.notifications.domain.NotificationFamily;
import java.time.Instant;
import java.util.UUID;

/** Native scalar keyset projection includes both non-null sort keys and the original family. */
public record NotificationRow(
    UUID id, UUID matchId, Instant createdAt, NotificationFamily family, boolean read) {}
