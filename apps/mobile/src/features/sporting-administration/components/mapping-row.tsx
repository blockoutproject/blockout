import { ChevronRight } from "lucide-react-native";
import type { ReactNode } from "react";
import { Pressable, StyleSheet, Text, View } from "react-native";
import { controlOpacity } from "@/shared/components/control-styles";
import { Skeleton } from "@/shared/components/skeleton";
import { Surface } from "@/shared/components/surface";
import {
  StatusBadge,
  type StatusBadgeTone,
} from "@/shared/components/status-badge";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

type RowBadge = Readonly<{ label: string; tone: StatusBadgeTone }>;
type BadgePlacement = "trailing" | "below";

/** Pack and pool rows share one visual and accessible disclosure pattern. */
export function MappingRow({
  label,
  detail,
  badges,
  badgePlacement = "trailing",
  onPress,
}: Readonly<{
  label: string;
  detail?: string;
  badges: readonly RowBadge[];
  badgePlacement?: BadgePlacement;
  onPress: () => void;
}>) {
  const { colors } = useTheme();
  return (
    <Pressable
      accessibilityRole="link"
      accessibilityLabel={[label, detail, ...badges.map((badge) => badge.label)]
        .filter(Boolean)
        .join(", ")}
      onPress={onPress}
      style={({ pressed }) => ({ opacity: controlOpacity(false, pressed) })}
    >
      <MappingRowFrame
        badgePlacement={badgePlacement}
        badges={badges.map((badge) => (
          <StatusBadge key={badge.label} {...badge} />
        ))}
        disclosure={
          <ChevronRight
            accessible={false}
            size={tokens.size.icon.sm}
            color={colors.icon}
          />
        }
      >
        <Text style={[tokens.typography.strong, { color: colors.text }]}>
          {label}
        </Text>
        {detail && (
          <Text
            style={[
              tokens.typography.metadata,
              { color: colors.secondaryText },
            ]}
          >
            {detail}
          </Text>
        )}
      </MappingRowFrame>
    </Pressable>
  );
}

/** Reserves the card's text, status and disclosure slots without inventing a classification. */
export function MappingRowSkeleton({
  badgePlacement,
}: Readonly<{ badgePlacement: BadgePlacement }>) {
  return (
    <MappingRowFrame
      badgePlacement={badgePlacement}
      badges={
        <>
          <Skeleton width={72} height={tokens.size.icon.md} />
          {badgePlacement === "below" && (
            <Skeleton width={86} height={tokens.size.icon.md} />
          )}
        </>
      }
      disclosure={
        <Skeleton width={tokens.size.icon.sm} height={tokens.size.icon.sm} />
      }
    >
      <TextSkeleton width="69%" />
      <TextSkeleton role="metadata" width="83%" />
    </MappingRowFrame>
  );
}

function MappingRowFrame({
  children,
  badges,
  badgePlacement,
  disclosure,
}: Readonly<{
  children: ReactNode;
  badges: ReactNode;
  badgePlacement: BadgePlacement;
  disclosure: ReactNode;
}>) {
  return (
    <Surface raised style={styles.row}>
      <View style={styles.copy}>
        {children}
        {badgePlacement === "below" && (
          <View style={styles.badges}>{badges}</View>
        )}
      </View>
      {badgePlacement === "trailing" && badges}
      {disclosure}
    </Surface>
  );
}

const styles = StyleSheet.create({
  row: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
    minHeight: 60,
    padding: tokens.spacing.md,
    borderRadius: tokens.radius.panelInset,
  },
  copy: { flex: 1, minWidth: 0, gap: tokens.spacing.xs },
  badges: { flexDirection: "row", flexWrap: "wrap", gap: tokens.spacing.xs },
});
