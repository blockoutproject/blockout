import { StyleSheet } from "react-native";
import { tokens } from "@/shared/theme/tokens";
import type { Theme } from "@/shared/theme/theme-provider";
import { divisionBorderColor } from "../presentation";

/** Fade the heading once. Virtualized continuations start and end on the same wash. */
export function calendarPoolSurface(
  colors: Theme["colors"],
  divisionColor: string | undefined,
  first: boolean,
) {
  const tint =
    divisionColor && `${divisionColor}${colors.calendarPoolSurfaceAlpha}`;
  const start =
    first && divisionColor
      ? `${divisionColor}${colors.calendarPoolHeaderAlpha}`
      : tint;
  return {
    backgroundColor: colors.surface,
    backgroundImage: divisionColor
      ? `linear-gradient(${start}, ${tint} 60%)`
      : undefined,
    borderColor: divisionBorderColor(colors, divisionColor),
    boxShadow: colors.cardShadow,
  };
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
  poolHeading: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.layout.surface.gap,
    paddingHorizontal: tokens.layout.surface.inset,
    paddingTop: tokens.layout.surface.inset,
  },
  poolCopy: { flex: 1, minWidth: 0, gap: tokens.spacing.xs },
  matchInset: {
    paddingHorizontal: tokens.layout.surface.inset,
    // Adjacent virtual rows contribute half of the same list gap.
    paddingVertical: tokens.layout.list.gap / 2,
  },
  firstMatch: { paddingTop: tokens.layout.surface.inset },
  lastMatch: { paddingBottom: tokens.layout.surface.inset },
  matchCard: {
    borderWidth: tokens.border.thin,
    borderRadius: tokens.radius.control,
    overflow: "hidden",
  },
  matchContent: { flexDirection: "row", alignItems: "stretch" },
  matchTeams: { flex: 1, minWidth: 0 },
  matchTeam: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
    minHeight: tokens.sporting.calendarMatch.teamMinHeight,
    padding: tokens.spacing.sm,
  },
  matchTime: { padding: tokens.spacing.xs, justifyContent: "center" },
});
