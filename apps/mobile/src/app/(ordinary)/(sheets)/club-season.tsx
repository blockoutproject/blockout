import { useIsFocused } from "expo-router";
import { useReportOrigin } from "@/features/support";
import {
  ClubSeasonSheet,
  useClubSeasonSelection,
} from "@/features/sporting/components/club-season-sheet";

export default function ClubSeasonRoute() {
  const focused = useIsFocused();
  const clubId = useClubSeasonSelection()?.request?.clubId;
  useReportOrigin(
    focused && clubId
      ? { screen: "club", targetType: "club", targetId: clubId }
      : undefined,
  );
  return <ClubSeasonSheet />;
}
