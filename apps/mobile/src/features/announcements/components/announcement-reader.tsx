import { useLayoutEffect } from "react";
import { AppState, Keyboard } from "react-native";
import { useAdvertising } from "@/features/advertising/advertising-provider";
import { useRecordAnnouncementEvent, type Announcement } from "../api/reader";
import { AnnouncementCard } from "./announcement-card";

interface ReaderProps {
  announcement: Announcement;
  automatic: boolean;
  markSeen(id: string): void;
  onClose(): void;
}

/** Each mount owns the publication selected at opening, independent of subsequent reads. */
export function AnnouncementReader({
  announcement: { id, message, endsAt },
  automatic,
  markSeen,
  onClose,
}: Readonly<ReaderProps>) {
  const { automaticAnnouncementDisplayed } = useAdvertising();
  const record = useRecordAnnouncementEvent();
  useLayoutEffect(() => Keyboard.dismiss(), []);

  function onShow() {
    if (
      AppState.currentState !== "active" ||
      Date.parse(endsAt) <= Date.now()
    ) {
      onClose();
      return;
    }
    if (automatic) {
      markSeen(id);
      automaticAnnouncementDisplayed();
    }
    record(id, automatic ? "automatic-display" : "voluntary-opening");
  }

  return (
    <AnnouncementCard
      message={message}
      onClose={onClose}
      reader={{
        id,
        onShow,
        onLink: () => record(id, "link-click"),
      }}
    />
  );
}
