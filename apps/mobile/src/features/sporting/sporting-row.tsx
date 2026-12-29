import { ChevronRight } from "lucide-react-native";
import { Pressable, StyleSheet, Text, View } from "react-native";
import { LoadingGroup } from "@/shared/components/loading-group";
import { ListSeparator } from "@/shared/components/list-separator";
import { LogoSkeleton } from "@/shared/components/skeleton";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { formatLabel, genderLabel } from "./classification-presentation";
import { SportingLogo } from "./components/sporting-identity";
import { SportingMedia } from "./media";
import { divisionTextColor } from "./presentation";
import type { SportingRowData } from "./sporting-row-data";

const row = tokens.sporting.row;

interface SportingRowProps extends SportingRowData {
  onOpen(kind: SportingRowData["kind"], id: string): void;
}

/** One link announces the same facts in the same order as the visible row. */
export function SportingRow({
  kind,
  identity,
  classification,
  season,
  city,
  onOpen,
}: Readonly<SportingRowProps>) {
  const { colors } = useTheme();
  const division = classification?.division;
  const logo = kind === "pool" ? division : identity;
  const details = [
    { key: "primary", label: division?.name ?? city },
    { key: "gender", label: genderLabel(classification?.gender) },
    { key: "format", label: formatLabel(classification?.format) },
    { key: "season", label: season },
  ].filter(({ label }) => label);
  const label = [identity.name, ...details.map((detail) => detail.label)].join(
    ", ",
  );

  return (
    <Pressable
      accessibilityRole="link"
      accessibilityLabel={label}
      onPress={() => onOpen(kind, identity.id)}
      style={styles.row}
    >
      <View
        style={[
          styles.crest,
          {
            outlineColor: division
              ? division.color + row.ringAlpha
              : colors.border,
            outlineWidth: division ? row.ringWidth : tokens.border.thin,
          },
        ]}
      >
        {logo ? (
          <SportingLogo
            identity={logo}
            kind={kind === "pool" ? "division" : kind}
            size={row.logoSize}
            themedFallback
          />
        ) : (
          <SportingMedia
            identity={identity}
            size={row.logoSize}
            themedFallback
          />
        )}
      </View>
      <View style={styles.identity}>
        <Text style={[tokens.typography.sportingName, { color: colors.text }]}>
          {identity.name}
        </Text>
        {details.length > 0 && (
          <View style={styles.details}>
            {details.map(({ key, label }) => {
              const primary = key === "primary";
              const accent = primary ? division?.color : undefined;
              return (
                <Text
                  key={key}
                  style={[
                    styles.badge,
                    primary && styles.primaryBadge,
                    {
                      backgroundColor: accent ?? colors.neutralSelection,
                      color: accent ? divisionTextColor(accent) : colors.text,
                    },
                  ]}
                >
                  {label}
                </Text>
              );
            })}
          </View>
        )}
      </View>
      <ChevronRight
        accessible={false}
        size={tokens.size.icon.sm}
        color={colors.icon}
        strokeWidth={3}
      />
    </Pressable>
  );
}

export function SportingRowSeparator() {
  return <ListSeparator gap={row.gap} />;
}

/** All six lists reserve the same three open rows during the initial read. */
export function SportingRowsLoading({ label }: Readonly<{ label: string }>) {
  return (
    <LoadingGroup label={label} style={styles.loading}>
      {Array.from({ length: 3 }, (_, index) => (
        <View key={index} style={[styles.row, styles.loadingRow]}>
          <LogoSkeleton size={row.logoSize} />
          <View style={styles.identity}>
            <TextSkeleton role="navigation" width="65%" />
            <TextSkeleton role="metadata" width="50%" />
          </View>
        </View>
      ))}
    </LoadingGroup>
  );
}

const styles = StyleSheet.create({
  row: {
    minHeight: row.minHeight,
    flexDirection: "row",
    alignItems: "center",
    paddingVertical: tokens.spacing.compact,
    paddingLeft: tokens.spacing.tight,
    paddingRight: tokens.spacing.xs,
    gap: tokens.spacing.md,
  },
  crest: { borderRadius: tokens.radius.full },
  identity: { flex: 1, gap: tokens.spacing.xs },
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
  loading: { gap: row.gap },
  loadingRow: { gap: tokens.spacing.lg },
});
