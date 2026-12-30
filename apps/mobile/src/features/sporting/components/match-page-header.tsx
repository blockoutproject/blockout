import { useContext } from "react";
import { StyleSheet, Text, View } from "react-native";
import Animated, {
  clamp,
  useAnimatedStyle,
  useDerivedValue,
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

const crestSize = tokens.sporting.identity.compactLogo;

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
  const reveal = useDerivedValue(() => {
    const height = summaryHeight.get();
    const progress = height ? clamp((offset?.get() ?? 0) / height, 0, 1) : 0;
    return reducedMotion ? Number(progress >= 1) : progress;
  });
  const backdrop = useAnimatedStyle(() => ({ opacity: reveal.get() }));
  const gap = useAnimatedStyle(() => ({
    gap: tokens.spacing.sm * reveal.get(),
  }));
  // Reserve space as the crests appear so a long status does not jump on the first scroll.
  const crest = useAnimatedStyle(() => ({
    opacity: reveal.get(),
    width: crestSize * reveal.get(),
    transform: [{ scale: reveal.get() }],
  }));

  function teamCrest(identity: MatchSummaryResponse["home"]) {
    return (
      <Animated.View style={[styles.crest, crest]}>
        <SportingLogo
          kind="team"
          identity={identity}
          size={crestSize}
          themedFallback
        />
      </Animated.View>
    );
  }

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
            backdrop,
          ]}
        />
      </View>
      <PageHeader
        title={`${match.home.name} - ${label} - ${match.away.name}`}
        titleAlignment="center"
      >
        <Animated.View
          pointerEvents="none"
          aria-hidden
          style={[styles.recap, gap]}
        >
          {teamCrest(match.home)}
          <View style={[styles.status, { backgroundColor: colors.surface }]}>
            <Text
              numberOfLines={1}
              style={[tokens.typography.label, { color: colors.text }]}
            >
              {label}
            </Text>
          </View>
          {teamCrest(match.away)}
        </Animated.View>
      </PageHeader>
    </View>
  );
}

const styles = StyleSheet.create({
  recap: {
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "center",
    maxWidth: "100%",
  },
  crest: { alignItems: "center" },
  status: {
    flexShrink: 1,
    justifyContent: "center",
    minHeight: tokens.sporting.match.statusHeight,
    paddingHorizontal: tokens.spacing.md,
    borderRadius: tokens.radius.full,
  },
});
