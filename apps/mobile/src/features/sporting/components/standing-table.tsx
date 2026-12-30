import type { ComponentProps } from "react";
import { StyleSheet, Text, View } from "react-native";
import Animated from "react-native-reanimated";
import type { StandingRowResponse } from "../../../../.generated/schemas/index.zod";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { SportingLink } from "../link";
import { SportingMedia } from "../media";
import {
  publishedStatistic,
  standingColumnLabel,
  standingPointsColumn,
  standingVisibleColumns,
} from "../model/standing-columns";
import { SportingLogo } from "./sporting-identity";
import { StandingRank } from "./standing-rank";

interface StandingTableProps {
  rows: readonly StandingRowResponse[];
  columns: readonly string[];
  active: boolean;
  highlightTeamId?: string;
  divisionColor?: string;
  style?: ComponentProps<typeof Animated.View>["style"];
}

/** Keep all rows in published order, including unmatched teams and ties. */
export function StandingTable({
  rows,
  columns,
  active,
  highlightTeamId,
  divisionColor,
  style,
}: Readonly<StandingTableProps>) {
  const { colors } = useTheme();
  const visible = standingVisibleColumns(columns);
  const points = standingPointsColumn(visible);
  const counts = visible.filter((column) => column !== points);

  function renderRow(
    { team, sourceName, statistics }: StandingRowResponse,
    index: number,
  ) {
    const rank = index + 1;
    const key = `${rank}:${team?.id ?? "unlinked"}`;
    const highlighted = !!team && team.id === highlightTeamId;
    const label = [
      sourceName,
      `Rang ${rank}`,
      visible
        .map(
          (column) =>
            `${column} : ${publishedStatistic(statistics, column) ?? "non renseigné"}`,
        )
        .join(", "),
    ]
      .filter(Boolean)
      .join(". ");

    function renderStatistic(column: string) {
      const isPoints = column === points;
      return (
        <View
          key={column}
          style={[
            isPoints ? styles.points : styles.count,
            {
              backgroundColor: isPoints
                ? colors.inverse
                : colors.neutralSelection,
            },
          ]}
        >
          <Text
            style={[
              isPoints
                ? tokens.typography.heading
                : tokens.typography.sportingAttribute,
              { color: isPoints ? colors.onInverse : colors.text },
            ]}
          >
            {publishedStatistic(statistics, column) ?? "-"}
          </Text>
          <Text
            style={[
              tokens.typography.metadata,
              { color: isPoints ? colors.onInverse : colors.secondaryText },
            ]}
          >
            {standingColumnLabel(column)}
          </Text>
        </View>
      );
    }

    const content = (
      <>
        {highlighted && (
          <View
            style={[
              styles.marker,
              { backgroundColor: divisionColor ?? colors.text },
            ]}
          />
        )}
        <StandingRank rank={rank} />
        {team ? (
          <SportingLogo
            identity={team}
            kind="team"
            size={tokens.sporting.standingsLogoSize}
            themedFallback
          />
        ) : (
          <SportingMedia
            identity={{ name: sourceName }}
            size={tokens.sporting.standingsLogoSize}
            themedFallback
          />
        )}
        <View style={standingsLayout.copy}>
          <Text
            numberOfLines={1}
            style={[tokens.typography.strong, { color: colors.text }]}
          >
            {sourceName}
          </Text>
          {counts.length > 0 && (
            <View style={standingsLayout.counts}>
              {counts.map(renderStatistic)}
            </View>
          )}
        </View>
        {points && renderStatistic(points)}
      </>
    );
    return team ? (
      <SportingLink
        key={key}
        kind="team"
        id={team.id}
        label={label}
        active={active}
        selected={highlighted}
        style={standingsLayout.row}
      >
        {content}
      </SportingLink>
    ) : (
      <View
        key={key}
        accessible
        accessibilityLabel={label}
        style={standingsLayout.row}
      >
        {content}
      </View>
    );
  }

  return <Animated.View style={style}>{rows.map(renderRow)}</Animated.View>;
}

/** Both the table and its initial read reserve the same anchors. */
export const standingsLayout = StyleSheet.create({
  row: {
    flexDirection: "row",
    alignItems: "center",
    paddingVertical: tokens.sporting.standingsGap,
    gap: tokens.sporting.standingsGap,
    minHeight: tokens.sporting.standingsRowMinHeight,
  },
  copy: { flex: 1, gap: tokens.sporting.standingsCopyGap },
  counts: { flexDirection: "row", flexWrap: "wrap", gap: tokens.spacing.xs },
});

const styles = StyleSheet.create({
  marker: {
    position: "absolute",
    left: -tokens.spacing.sm,
    height: tokens.sporting.standingsMarkerHeight,
    width: tokens.sporting.standingsMarkerWidth,
    borderRadius: tokens.radius.full,
  },
  count: {
    maxWidth: "100%",
    flexDirection: "row",
    alignItems: "center",
    columnGap: tokens.spacing.xs,
    paddingHorizontal: tokens.spacing.sm,
    paddingVertical: tokens.spacing.optical,
    borderRadius: tokens.radius.badge,
    transform: tokens.slant,
  },
  points: {
    ...tokens.sporting.scoreCell,
    minWidth: tokens.sporting.standingsPointsWidth,
    minHeight: tokens.sporting.standingsPointsHeight,
    maxWidth: "28%",
    paddingVertical: tokens.spacing.optical,
  },
});
