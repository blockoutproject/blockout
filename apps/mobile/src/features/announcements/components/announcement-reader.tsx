import { useEffect, useRef, useState } from "react";
import { Platform } from "react-native";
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
  const { automaticAnnouncementDisplayed, endAnnouncement } = useAdvertising();
  const record = useRecordAnnouncementEvent();
  const shown = useRef(false);
  const [visible, setVisible] = useState(true);
  useEffect(() => endAnnouncement, [endAnnouncement]);

  function onShow() {
    if (shown.current || !visible) {
      return;
    }
    if (Date.parse(endsAt) <= Date.now()) {
      onClose();
      return;
    }
    shown.current = true;
    markSeen(id);
    if (automatic) {
      automaticAnnouncementDisplayed();
    }
    record(id, automatic ? "automatic-display" : "voluntary-opening");
  }

  function dismiss() {
    // On iOS wait for the native fade to end before releasing deferred consent.
    if (Platform.OS === "ios" && shown.current) {
      setVisible(false);
    } else {
      onClose();
    }
  }

  return (
    <AnnouncementCard
      message={message}
      onClose={dismiss}
      reader={{
        id,
        visible,
        onShow,
        onDismiss: onClose,
        onLink: () => record(id, "link-click"),
      }}
    />
  );
}
