import { ChevronRight } from "lucide-react-native";
import { Pressable, StyleSheet, Text, View } from "react-native";
import { LoadingGroup } from "@/shared/components/loading-group";
import { Skeleton } from "@/shared/components/skeleton";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { mixHex, solidForeground } from "@/shared/theme/solid-foreground";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { formatLabel, genderLabel } from "../classification-presentation";
import type { SportingEntityRowData } from "../entity-row-data";
import { SportingLogo } from "./sporting-identity";
import { SportingMedia } from "./sporting-media";

interface SportingEntityRowProps extends SportingEntityRowData {
  onOpen(kind: SportingEntityRowData["kind"], id: string): void;
}

const { crestSize, ringWidth } = tokens.sporting.entityRow;

/** The pool borrows its division's artwork, never its navigation target. */
export function SportingEntityRow({
  kind,
  identity,
  classification,
  city,
  seasonLabel,
  onOpen,
}: Readonly<SportingEntityRowProps>) {
  const { colors } = useTheme();
  const division = classification?.division;
  const logo = kind === "pool" ? division : identity;
  const badge = division?.name ?? city;
  const gender = genderLabel(classification?.gender);
  const format = formatLabel(classification?.format);
  const details = [gender, format, seasonLabel].filter(Boolean);
  const label = [identity.name, badge, ...details].filter(Boolean).join(", ");
  const accent = division?.color;

  return (
    <Pressable
      accessibilityRole="link"
      accessibilityLabel={label}
      onPress={() => onOpen(kind, identity.id)}
      style={styles.row}
    >
      <View style={styles.crest}>
        <View
          style={[
            styles.ring,
            {
              borderColor: accent
                ? accent + tokens.sporting.divisionRingAlpha
                : colors.border,
              borderWidth: kind === "club" ? tokens.border.thin : ringWidth,
            },
          ]}
        >
          {logo ? (
            <SportingLogo
              identity={logo}
              kind={kind === "pool" ? "division" : kind}
              size={crestSize}
              presentation="row"
            />
          ) : (
            <SportingMedia
              identity={identity}
              kind="division"
              size={crestSize}
              presentation="row"
            />
          )}
        </View>
      </View>
      <View style={styles.identity}>
        <Text style={[styles.name, { color: colors.text }]}>
          {identity.name}
        </Text>
        {(badge || details.length > 0) && (
          <View style={styles.details}>
            {badge && (
              <Text
                style={[
                  styles.badge,
                  accent
                    ? divisionBadge(accent)
                    : {
                        color: colors.text,
                        backgroundColor: colors.mediaPlaceholder,
                      },
                ]}
              >
                {badge}
              </Text>
            )}
            {details.length > 0 && (
              <View style={styles.details}>
                {details.map((fact) => (
                  <Text
                    key={fact}
                    style={[styles.fact, { color: colors.secondaryText }]}
                  >
                    {fact}
                  </Text>
                ))}
              </View>
            )}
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

/** Use the same light division tint in both themes and darken bright inks. */
function divisionBadge(color: string) {
  return {
    backgroundColor: mixHex(color, "#FFFFFF", 0.85),
    color: mixHex(
      color,
      "#000000",
      solidForeground(color) === "#000000" ? 0.56 : 0.15,
    ),
  };
}

export function SportingEntityRowLoading({
  label,
}: Readonly<{ label: string }>) {
  return (
    <LoadingGroup label={label}>
      {[0, 1, 2].map((index) => (
        <View key={index} style={styles.row}>
          <View style={styles.crest}>
            <Skeleton
              width={crestSize}
              height={crestSize}
              radius={tokens.radius.full}
            />
          </View>
          <View style={styles.identity}>
            <TextSkeleton role="navigation" width="70%" />
            <TextSkeleton role="metadata" width="54%" />
          </View>
        </View>
      ))}
    </LoadingGroup>
  );
}

const styles = StyleSheet.create({
  row: {
    flexDirection: "row",
    alignItems: "center",
    minHeight: tokens.sporting.entityRow.minHeight,
    paddingLeft: tokens.spacing.optical,
    paddingRight: tokens.spacing.xs,
    gap: tokens.spacing.md,
  },
  crest: { width: crestSize + ringWidth * 2, alignItems: "center" },
  ring: { borderRadius: tokens.radius.full, overflow: "hidden" },
  identity: {
    flex: 1,
    minWidth: 0,
    gap: tokens.spacing.optical,
    paddingVertical: tokens.sporting.entityRow.inset,
  },
  name: tokens.typography.sportingRowName,
  details: {
    flexDirection: "row",
    flexWrap: "wrap",
    maxWidth: "100%",
    alignItems: "center",
    columnGap: tokens.spacing.sm,
    rowGap: tokens.spacing.xs,
  },
  fact: tokens.typography.sportingRowDetail,
  badge: {
    ...tokens.typography.sportingRowDetail,
    fontFamily: tokens.typography.navigation.fontFamily,
    letterSpacing: -0.19,
    maxWidth: "100%",
    paddingVertical: 3,
    paddingHorizontal: tokens.spacing.sm,
    borderRadius: tokens.radius.sm,
    overflow: "hidden",
    transform: [{ skewX: "-6deg" }],
  },
});
