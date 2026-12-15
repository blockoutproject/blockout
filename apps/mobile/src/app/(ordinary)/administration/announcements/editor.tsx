import { Redirect, useLocalSearchParams } from "expo-router";
import { z } from "zod";
import { AnnouncementEditorScreen } from "@/features/announcements/screens/editor-screen";

export default function AnnouncementEditorRoute() {
  const { id } = useLocalSearchParams<{ id?: string }>();
  if (id !== undefined && !z.uuid().safeParse(id).success) {
    return <Redirect href="/administration/announcements" />;
  }
  return <AnnouncementEditorScreen key={id} id={id} />;
}
