import { useContext } from "react";
import { StyleSheet, Text, View } from "react-native";
import Animated, {
  clamp,
  useAnimatedStyle,
  type SharedValue,
} from "react-native-reanimated";
import type { MatchSummaryResponse } from "../../../../.generated/schemas/index.zod";
import { NavigationSafeAreaContext } from "@/shared/components/navigation-backdrop";
import { PageScrollContext } from "@/shared/components/page-scroll-binding";
import { PageHeader } from "@/shared/components/page-header";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { matchStatusLabel } from "../model/match-presentation";
import { SportingLogo } from "./sporting-identity";

/** The status stays centered. The two crests replace the expanded teams as the summary leaves the viewport. */
export function MatchPageHeader({
  match,
  summaryHeight,
}: Readonly<{
  match: MatchSummaryResponse;
  summaryHeight: SharedValue<number>;
}>) {
  const offset = useContext(PageScrollContext)?.offset;
  const top = useContext(NavigationSafeAreaContext);
  const { colors, reducedMotion } = useTheme();
  const division = match.pool.classification.division;
  const label = matchStatusLabel(match);
  const collapsed = useAnimatedStyle(() => {
    const height = summaryHeight.get();
    const progress = height ? clamp((offset?.get() ?? 0) / height, 0, 1) : 0;
    const opacity = reducedMotion ? Number(progress >= 1) : progress;
    // Leave the entire title width to longer statuses before the logos appear.
    return { opacity, display: opacity ? "flex" : "none" };
  });

  return (
    <View>
      <View
        pointerEvents="none"
        style={[
          StyleSheet.absoluteFill,
          { top: -top, backgroundColor: division?.color ?? colors.page },
        ]}
      >
        {division && (
          <View
            style={[
              StyleSheet.absoluteFill,
              { backgroundColor: colors.sporting.divisionTop },
            ]}
          />
        )}
        <Animated.View
          style={[
            StyleSheet.absoluteFill,
            { backgroundColor: colors.page },
            collapsed,
          ]}
        />
      </View>
      <PageHeader
        title={`${match.home.name} - ${label} - ${match.away.name}`}
        titleAlignment="center"
      >
        <View pointerEvents="none" aria-hidden style={styles.recap}>
          <Animated.View style={collapsed}>
            <SportingLogo
              kind="team"
              identity={match.home}
              size={tokens.sporting.identity.compactLogo}
              themedFallback
            />
          </Animated.View>
          <View style={[styles.status, { backgroundColor: colors.surface }]}>
            <Text
              numberOfLines={1}
              style={[tokens.typography.label, { color: colors.text }]}
            >
              {label}
            </Text>
          </View>
          <Animated.View style={collapsed}>
            <SportingLogo
              kind="team"
              identity={match.away}
              size={tokens.sporting.identity.compactLogo}
              themedFallback
            />
          </Animated.View>
        </View>
      </PageHeader>
    </View>
  );
}

const styles = StyleSheet.create({
  recap: {
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "center",
    gap: tokens.spacing.sm,
    maxWidth: "100%",
  },
  status: {
    flexShrink: 1,
    justifyContent: "center",
    minHeight: tokens.sporting.match.statusHeight,
    paddingHorizontal: tokens.spacing.md,
    borderRadius: tokens.radius.full,
  },
});
