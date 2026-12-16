import { StyleSheet } from "react-native";
import { tokens } from "@/shared/theme/tokens";

/** Keep the unframed time column aligned with the team inset as text grows. */
export function calendarTimeWidth(fontScale: number) {
  return (
    tokens.sporting.calendarMatch.timeWidth * fontScale + tokens.border.thin
  );
}

/** Layout shared by the virtualized calendar and its initial placeholders. */
export const calendarStyles = StyleSheet.create({
  dateHeading: {
    gap: tokens.spacing.xs,
    paddingTop: tokens.spacing.sm,
    paddingRight: tokens.spacing.xs,
  },
  stackedDate: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
    paddingBottom: tokens.spacing.sm,
  },
  groupPart: {
    paddingHorizontal: tokens.border.thin,
    overflow: "hidden",
  },
  groupStart: {
    paddingTop: tokens.border.thin,
    borderTopLeftRadius: tokens.radius.panel,
    borderTopRightRadius: tokens.radius.panel,
  },
  groupEnd: {
    paddingBottom: tokens.border.thin,
    borderBottomLeftRadius: tokens.radius.panel,
    borderBottomRightRadius: tokens.radius.panel,
  },
  poolHeading: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.layout.surface.gap,
    paddingHorizontal: tokens.layout.surface.inset,
    paddingTop: tokens.spacing.md,
  },
  poolCopy: { flex: 1, minWidth: 0, gap: tokens.spacing.xs },
  matchInset: {
    paddingHorizontal: tokens.layout.surface.inset,
    // Adjacent virtual rows contribute half of the same list gap.
    paddingVertical: tokens.layout.list.gap / 2,
  },
  firstMatch: { paddingTop: tokens.spacing.md },
  lastMatch: { paddingBottom: tokens.spacing.md },
  matchCard: {
    borderRadius: tokens.radius.control,
    overflow: "hidden",
  },
  matchContent: { flexDirection: "row", alignItems: "stretch" },
  matchTeams: {
    flex: 1,
    minWidth: 0,
    paddingVertical: tokens.border.thin,
    paddingLeft: tokens.border.thin,
  },
  matchTeam: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
    minHeight: tokens.sporting.calendarMatch.teamMinHeight,
    paddingHorizontal: tokens.spacing.sm,
  },
  teamIdentity: {
    flex: 1,
    minWidth: 0,
    alignSelf: "stretch",
    flexDirection: "row",
    alignItems: "center",
    paddingVertical: tokens.spacing.sm,
    gap: tokens.spacing.sm,
  },
  scoreSlot: {
    minWidth: tokens.touch.minimum,
    paddingVertical: tokens.spacing.sm,
    alignItems: "center",
    justifyContent: "center",
  },
  matchTime: { padding: tokens.spacing.xs, justifyContent: "center" },
});
