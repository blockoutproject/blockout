import { useContext } from "react";
import { StyleSheet, Text, View } from "react-native";
import Animated, {
  clamp,
  Easing,
  useAnimatedStyle,
  useDerivedValue,
  withTiming,
} from "react-native-reanimated";
import type { MatchSummaryResponse } from "../../../../.generated/schemas/index.zod";
import { NavigationSafeAreaContext } from "@/shared/components/navigation-backdrop";
import { PageScrollContext } from "@/shared/components/page-scroll-binding";
import { PageHeader } from "@/shared/components/page-header";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { matchScoreLabel, matchStatusLabel } from "../model/match-presentation";
import { divisionTextColor } from "../presentation";
import type { MatchBadgeLayout } from "./match-teams";
import { ScorePair, scoreBadgeStyle } from "./score-pair";
import { SportingLogo } from "./sporting-identity";

const crestSize = tokens.sporting.identity.compactLogo;
const shift = tokens.motion.contentReveal.initialTranslateY;

function DivisionTint({ color }: Readonly<{ color: string }>) {
  const { colors } = useTheme();
  return (
    <View style={[StyleSheet.absoluteFill, { backgroundColor: color }]}>
      <View
        style={[
          StyleSheet.absoluteFill,
          { backgroundColor: colors.sporting.divisionTop },
        ]}
      />
    </View>
  );
}

/** Paint behind the native refresh control, leaving the bottom overscroll untouched. */
export function MatchRefreshBackground({ color }: Readonly<{ color: string }>) {
  const page = useContext(PageScrollContext);
  const pull = useAnimatedStyle(() => ({
    height:
      (page?.contentInset ?? 0) + Math.max(0, -(page?.offset?.get() ?? 0)),
  }));
  return (
    <Animated.View pointerEvents="none" style={[styles.refresh, pull]}>
      <DivisionTint color={color} />
    </Animated.View>
  );
}

export function MatchPageHeader({
  match,
  badgeLayout,
}: Readonly<{
  match: MatchSummaryResponse;
  badgeLayout: MatchBadgeLayout;
}>) {
  const offset = useContext(PageScrollContext)?.offset;
  const top = useContext(NavigationSafeAreaContext);
  const { colors, reducedMotion } = useTheme();
  const division = match.pool.classification.division;
  const label = matchStatusLabel(match);
  const score = matchScoreLabel(match.result);
  const backgroundColor = division?.color ?? colors.inverse;
  const title = score ? `${label}, ${score}` : label;
  const reveal = useDerivedValue(() => {
    const bottom = badgeLayout.rowTop.get() + badgeLayout.bottom.get();
    const progress = bottom ? clamp((offset?.get() ?? 0) / bottom, 0, 1) : 0;
    return reducedMotion ? Number(progress >= 1) : progress;
  });
  // Finish the handoff even if scrolling stops at the very edge of the badge.
  const collapsed = useDerivedValue(() => reveal.get() >= 1);
  const transition = useDerivedValue(() => {
    if (!score) {
      return 0;
    }
    const target = Number(collapsed.get());
    return reducedMotion
      ? target
      : withTiming(target, {
          duration: tokens.motion.compact.duration,
          easing: Easing.bezier(...tokens.motion.compact.easing),
        });
  });
  const backdrop = useAnimatedStyle(() => ({ opacity: reveal.get() }));
  const status = useAnimatedStyle(() => ({
    opacity: 1 - transition.get(),
    transform: [
      {
        translateY: -transition.get() * shift,
      },
    ],
  }));
  const recap = useAnimatedStyle(() => {
    const visible = score ? transition.get() : 1;
    return {
      opacity: visible,
      transform: [
        {
          translateY: (1 - visible) * shift,
        },
      ],
      gap: tokens.spacing.sm * reveal.get(),
    };
  });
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

  const statusPill = (
    <View style={[styles.status, { backgroundColor: colors.surface }]}>
      <Text
        numberOfLines={1}
        style={[tokens.typography.label, { color: colors.text }]}
      >
        {label}
      </Text>
    </View>
  );

  return (
    <View>
      <View
        pointerEvents="none"
        style={[
          StyleSheet.absoluteFill,
          { top: -top, backgroundColor: colors.page },
        ]}
      >
        {division && <DivisionTint color={division.color} />}
        <Animated.View
          style={[
            StyleSheet.absoluteFill,
            { backgroundColor: colors.page },
            backdrop,
          ]}
        />
      </View>
      <PageHeader
        title={`${match.home.name} - ${title} - ${match.away.name}`}
        titleAlignment="center"
      >
        <View pointerEvents="none" aria-hidden style={styles.viewport}>
          <Animated.View style={[styles.recap, recap]}>
            {teamCrest(match.home)}
            {score ? (
              <View style={[scoreBadgeStyle, { backgroundColor }]}>
                <ScorePair
                  home={match.result?.homeSets}
                  away={match.result?.awaySets}
                  color={divisionTextColor(backgroundColor)}
                />
              </View>
            ) : (
              statusPill
            )}
            {teamCrest(match.away)}
          </Animated.View>
          {score && (
            <Animated.View
              style={[StyleSheet.absoluteFill, styles.center, status]}
            >
              {statusPill}
            </Animated.View>
          )}
        </View>
      </PageHeader>
    </View>
  );
}

const styles = StyleSheet.create({
  refresh: { position: "absolute", top: 0, left: 0, right: 0 },
  viewport: { width: "100%", alignItems: "center" },
  center: { alignItems: "center", justifyContent: "center" },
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
