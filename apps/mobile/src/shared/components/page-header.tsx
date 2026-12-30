import { backOrHome } from "@/shared/native/home-href";
import { useRouter } from "expo-router";
import { useContext, type ReactNode } from "react";
import { PagedTabCollapseContext } from "./paged-tab-context";
import { ArrowLeft, ChevronLeft } from "lucide-react-native";
import { Platform, StyleSheet, Text, View } from "react-native";
import Animated, {
  clamp,
  Easing,
  useAnimatedProps,
  useAnimatedStyle,
  useDerivedValue,
  type SharedValue,
} from "react-native-reanimated";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { solidForeground } from "@/shared/theme/solid-foreground";
import { IconButton } from "./icon-button";

/** Ordinary page chrome; tab roots omit Back, while details use history or their owning departure. */
export interface PageHeaderProps {
  title?: string;
  subtitle?: string;
  subtitleBackgroundColor?: string;
  /** Decorative artwork and the title stack align together between the navigation rails. */
  titleArtwork?: ReactNode;
  /** A composed compact identity may replace the title stack between the navigation rails. */
  children?: ReactNode;
  /** Trailing controls remain available independently of the detail read. */
  action?: ReactNode;
  back?: boolean;
  /** Center reserves one control on each side of the Match recap or fallback title. */
  titleAlignment?: "start" | "center";
  /** A nested destination can leave through its own stack instead of the global tab history. */
  onBack?: () => void;
  /** Native scroll distance reveals only the identity; null keeps it hidden until a scroller is available. */
  revealOffset?: SharedValue<number> | null;
}

export function PageHeader({
  title,
  subtitle,
  subtitleBackgroundColor,
  titleArtwork,
  children,
  action,
  back = true,
  titleAlignment = "start",
  onBack,
  revealOffset,
}: Readonly<PageHeaderProps>) {
  const { colors, reducedMotion } = useTheme();
  const centered = titleAlignment === "center";
  const collapse = useContext(PagedTabCollapseContext);
  const collapsible = revealOffset !== undefined || collapse !== null;
  const heading = subtitle && title ? `${title}, ${subtitle}` : title;
  const visibility = useDerivedValue(() => {
    if (!collapsible) {
      return 1;
    }
    const progress =
      collapse?.get() ??
      clamp(
        (revealOffset?.get() ?? 0) /
          tokens.motion.navigation.headerRevealDistance,
        0,
        1,
      );
    return reducedMotion ? Number(progress >= 1) : Easing.quad(progress);
  });
  const reveal = useAnimatedStyle(() => ({ opacity: visibility.get() }));
  const accessibility = useAnimatedProps(() => {
    // The expanded heading remains accessible until the pager finishes folding.
    const hidden = collapse ? collapse.get() < 1 : visibility.get() <= 0;
    return {
      accessible: !hidden && Boolean(heading),
      accessibilityElementsHidden: hidden,
      importantForAccessibility: hidden
        ? ("no-hide-descendants" as const)
        : ("auto" as const),
    };
  });
  const backButton = back ? <BackButton onPress={onBack} /> : null;
  return (
    <View
      style={[
        styles.header,
        !centered && styles.startHeader,
        collapse && styles.sportingHeader,
      ]}
    >
      {centered ? (
        <View style={styles.centeredRail}>{backButton}</View>
      ) : (
        backButton
      )}
      <Animated.View
        accessible={Boolean(heading)}
        accessibilityRole={heading ? "header" : undefined}
        accessibilityLabel={heading}
        animatedProps={accessibility}
        style={[styles.identity, centered && styles.centeredIdentity, reveal]}
      >
        {children ||
          (title ? (
            <>
              {titleArtwork && (
                <View pointerEvents="none" aria-hidden>
                  {titleArtwork}
                </View>
              )}
              <View aria-hidden={collapsible} style={styles.copy}>
                <Text
                  numberOfLines={1}
                  ellipsizeMode="tail"
                  style={[
                    styles.title,
                    centered && styles.centeredText,
                    { color: colors.text },
                  ]}
                >
                  {title}
                </Text>
                {!!subtitle && (
                  <Text
                    numberOfLines={1}
                    ellipsizeMode="tail"
                    style={[
                      styles.subtitle,
                      centered && styles.centeredText,
                      subtitleBackgroundColor
                        ? [
                            styles.badge,
                            {
                              backgroundColor: subtitleBackgroundColor,
                              color: solidForeground(subtitleBackgroundColor),
                            },
                          ]
                        : { color: colors.secondaryText },
                    ]}
                  >
                    {subtitle}
                  </Text>
                )}
              </View>
            </>
          ) : null)}
      </Animated.View>
      {(action || centered) && (
        <View style={[styles.actions, centered && styles.centeredRail]}>
          {action}
        </View>
      )}
    </View>
  );
}

const BackIcon = Platform.OS === "android" ? ArrowLeft : ChevronLeft;

export function BackButton({
  onPress,
  targetSize,
}: Readonly<{ onPress?: () => void; targetSize?: number }>) {
  const router = useRouter();
  const { colors } = useTheme();
  return (
    <IconButton
      surface="header"
      label="Retour"
      targetSize={targetSize}
      onPress={onPress ?? (() => backOrHome(router))}
    >
      <BackIcon
        accessible={false}
        color={colors.icon}
        size={tokens.size.icon.lg}
      />
    </IconButton>
  );
}

const styles = StyleSheet.create({
  header: {
    flexDirection: "row",
    alignItems: "center",
    minHeight: tokens.layout.header,
    paddingHorizontal: tokens.spacing.lg,
  },
  startHeader: { gap: tokens.spacing.sm },
  sportingHeader: {
    paddingHorizontal: tokens.sporting.identity.inset,
    paddingVertical:
      (tokens.sporting.identity.headerHeight - tokens.touch.minimum) / 2,
  },
  actions: {
    gap: tokens.spacing.sm,
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "flex-end",
  },
  centeredRail: { width: tokens.size.control.default },
  identity: {
    flex: 1,
    minWidth: 0,
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
  },
  centeredIdentity: { justifyContent: "center" },
  copy: { flexShrink: 1, minWidth: 0, gap: tokens.spacing.none },
  title: tokens.typography.navigation,
  subtitle: tokens.typography.metadata,
  badge: {
    ...tokens.typography.sportingBadge,
    alignSelf: "flex-start",
    maxWidth: "100%",
    overflow: "hidden",
    paddingHorizontal: tokens.sporting.row.primaryBadgeInset,
    borderRadius: tokens.radius.xs,
    transform: tokens.slant,
  },
  centeredText: { textAlign: "center" },
});
