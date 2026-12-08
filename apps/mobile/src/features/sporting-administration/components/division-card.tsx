import { ChevronRight } from "lucide-react-native";
import type { ReactNode } from "react";
import { Pressable, StyleSheet, Text, View } from "react-native";
import type { DivisionResponse } from "../../../../.generated/schemas/index.zod";
import { DivisionPaint } from "@/features/sporting/components/division-paint";
import { SportingMedia } from "@/features/sporting/components/sporting-media";
import { LoadingGroup } from "@/shared/components/loading-group";
import { Skeleton } from "@/shared/components/skeleton";
import { Surface } from "@/shared/components/surface";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { usePresentationLogo } from "../api/presentation-logo-query";

const logoSize = 52;

/** The catalogue artwork uses the protected presentation read and retains its fallback by identity. */
export function DivisionCard({
  division,
  onPress,
}: Readonly<{ division: DivisionResponse; onPress?: () => void }>) {
  const { colors } = useTheme();
  const artwork = usePresentationLogo(
    division.logo.effectiveUrl
      ? { kind: "division", id: division.id }
      : undefined,
    "effective",
  );

  return (
    <DivisionCardFrame
      name={division.name}
      onPress={onPress}
      borderColor={`${division.color}${colors.contextBorderAlpha}`}
      artwork={
        <>
          <DivisionPaint division={division} />
          <SportingMedia
            key={artwork?.dataUpdatedAt}
            identity={division}
            kind="division"
            pendingPlaceholder="skeleton"
            size={logoSize}
            uri={artwork?.data ?? undefined}
            loading={artwork?.isLoading}
            error={artwork?.isError}
          />
        </>
      }
      title={
        <Text style={[tokens.typography.strong, { color: colors.text }]}>
          {division.name}
        </Text>
      }
      palette={
        division.gradient ?? [division.color, division.color, division.color]
      }
      disclosure={
        onPress && (
          <ChevronRight
            accessible={false}
            size={tokens.size.icon.md}
            color={colors.icon}
          />
        )
      }
    />
  );
}

/** Keeps the same artwork, palette and disclosure slots while the catalogue is loading. */
export function DivisionsLoading() {
  const { colors } = useTheme();
  return (
    <LoadingGroup label="Chargement des divisions" style={styles.rows}>
      {[0, 1].map((index) => (
        <DivisionCardFrame
          key={index}
          artwork={
            <>
              <View
                style={[
                  StyleSheet.absoluteFill,
                  { backgroundColor: colors.skeletonHeader },
                ]}
              />
              <Skeleton
                width={logoSize}
                height={logoSize}
                shape="rectangle"
                radius={tokens.media.radius.preview}
              />
            </>
          }
          title={<TextSkeleton width={130} />}
          disclosure={
            <Skeleton
              width={tokens.size.icon.md}
              height={tokens.size.icon.md}
            />
          }
        />
      ))}
    </LoadingGroup>
  );
}

function DivisionCardFrame({
  name,
  onPress,
  borderColor,
  artwork,
  title,
  palette,
  disclosure,
}: Readonly<{
  name?: string;
  onPress?: () => void;
  borderColor?: string;
  artwork: ReactNode;
  title: ReactNode;
  palette?: readonly string[];
  disclosure?: ReactNode;
}>) {
  return (
    <Surface raised style={[styles.card, borderColor && { borderColor }]}>
      <Pressable
        accessibilityRole={onPress ? "link" : undefined}
        accessibilityLabel={name}
        accessibilityElementsHidden={!name}
        importantForAccessibility={name ? "auto" : "no-hide-descendants"}
        disabled={!onPress}
        onPress={onPress}
        style={({ pressed }) => [
          styles.body,
          { opacity: pressed ? tokens.opacity.pressed : 1 },
        ]}
      >
        <View style={styles.artwork}>{artwork}</View>
        <View style={styles.copy}>
          {title}
          <View style={styles.palette}>
            {(palette ?? [undefined, undefined, undefined]).map(
              (color, index) =>
                color === undefined ? (
                  <Skeleton
                    key={index}
                    width={swatchSize}
                    height={swatchSize}
                    radius={tokens.radius.xs}
                  />
                ) : (
                  <View
                    key={index}
                    style={[styles.swatch, { backgroundColor: color }]}
                  />
                ),
            )}
          </View>
        </View>
        {disclosure}
      </Pressable>
    </Surface>
  );
}

const swatchSize = 14;

const styles = StyleSheet.create({
  rows: { gap: tokens.layout.list.gap },
  card: { padding: 0 },
  body: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.lg,
    minHeight: 116,
    paddingRight: tokens.spacing.lg,
  },
  artwork: {
    width: 76,
    alignSelf: "stretch",
    alignItems: "center",
    justifyContent: "center",
  },
  copy: {
    flex: 1,
    minWidth: 0,
    gap: tokens.spacing.xl,
    paddingVertical: tokens.spacing.lg,
  },
  palette: { flexDirection: "row", gap: tokens.spacing.xs },
  swatch: {
    width: swatchSize,
    height: swatchSize,
    borderRadius: tokens.radius.xs,
  },
});
