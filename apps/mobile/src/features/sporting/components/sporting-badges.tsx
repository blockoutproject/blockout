import { StyleSheet, Text, View } from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { formatLabel, genderLabel } from "../classification-presentation";
import { divisionTextColor } from "../presentation";
import type { SportingRowData } from "../sporting-row-data";

const row = tokens.sporting.row;

/** List and calendar links announce exactly the badges they display. */
export function sportingDetails({
  identity,
  classification,
  city,
  season,
}: Readonly<Omit<SportingRowData, "kind">>) {
  const division = classification?.division;
  const details = [
    { key: "primary", label: division?.name ?? city, accent: division?.color },
    { key: "gender", label: genderLabel(classification?.gender) },
    { key: "format", label: formatLabel(classification?.format) },
    { key: "season", label: season },
  ].filter(({ label }) => label);
  const label = [identity.name, ...details.map((detail) => detail.label)].join(
    ", ",
  );

  return { division, details, label };
}

export function SportingBadges({
  details,
  tinted,
}: Readonly<{
  details: ReturnType<typeof sportingDetails>["details"];
  tinted?: boolean;
}>) {
  const { colors } = useTheme();
  if (!details.length) {
    return null;
  }
  const background = tinted
    ? colors.sporting.attribute
    : colors.neutralSelection;
  return (
    <View style={styles.details}>
      {details.map(({ key, label, accent }) => {
        const primary = key === "primary";
        return (
          <Text
            key={key}
            style={[
              styles.badge,
              primary && styles.primaryBadge,
              {
                backgroundColor: accent ?? background,
                color: accent ? divisionTextColor(accent) : colors.text,
              },
            ]}
          >
            {label}
          </Text>
        );
      })}
    </View>
  );
}

const styles = StyleSheet.create({
  details: { flexDirection: "row", flexWrap: "wrap", gap: tokens.spacing.xs },
  badge: {
    ...tokens.typography.sportingAttribute,
    maxWidth: "100%",
    paddingVertical: row.badgeVerticalInset,
    paddingHorizontal: row.badgeInset,
    borderRadius: tokens.radius.badge,
    overflow: "hidden",
    transform: tokens.slant,
  },
  primaryBadge: {
    ...tokens.typography.sportingBadge,
    paddingHorizontal: row.primaryBadgeInset,
  },
});
