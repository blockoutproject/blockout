import { ChevronRight } from "lucide-react-native";
import { Pressable, StyleSheet, Text, View } from "react-native";
import { LoadingGroup } from "@/shared/components/loading-group";
import { ListSeparator } from "@/shared/components/list-separator";
import { LogoSkeleton } from "@/shared/components/skeleton";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { SportingBadges, sportingDetails } from "./components/sporting-badges";
import { SportingCrest } from "./components/sporting-identity";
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
  const { division, details, label } = sportingDetails({
    identity,
    classification,
    season,
    city,
  });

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
        <SportingCrest
          identity={identity}
          kind={kind}
          division={division}
          size={row.logoSize}
          themedFallback
        />
      </View>
      <View style={styles.identity}>
        <Text style={[tokens.typography.sportingName, { color: colors.text }]}>
          {identity.name}
        </Text>
        <SportingBadges details={details} />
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
        <View key={index} style={styles.row}>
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
  loading: { gap: row.gap },
});
