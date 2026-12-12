import { useEffect, useState } from "react";
import {
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  View,
  useWindowDimensions,
} from "react-native";
import Animated, {
  cancelAnimation,
  Easing,
  useAnimatedStyle,
  useSharedValue,
  withTiming,
} from "react-native-reanimated";
import { scheduleOnRN } from "react-native-worklets";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

export interface AnnouncementBannerProps {
  text: string;
  tone: "informational" | "disruption";
}

type Reveal = "ready" | "running" | "paused" | "finished";
const pointsPerSecond = 28;

/** An inline notice that only moves on request and stays readable without motion. */
export function AnnouncementBanner({
  text,
  tone,
}: Readonly<AnnouncementBannerProps>) {
  const { colors, reducedMotion } = useTheme();
  const { fontScale } = useWindowDimensions();
  const appearance = colors.announcement.banner[tone];

  if (reducedMotion || fontScale > 1) {
    return (
      <View
        testID="announcement-banner"
        style={[styles.banner, { backgroundColor: appearance.surface }]}
      >
        <Text style={[styles.text, { color: appearance.ink }]}>{text}</Text>
      </View>
    );
  }
  return <BannerReveal key={text} text={text} appearance={appearance} />;
}

function BannerReveal({
  text,
  appearance,
}: Readonly<{ text: string; appearance: { surface: string; ink: string } }>) {
  const [viewport, setViewport] = useState(0);
  const [textWidth, setTextWidth] = useState(0);
  const [phase, setPhase] = useState<Reveal>("ready");
  const offset = useSharedValue(0);
  const distance = viewport > 0 ? Math.max(0, textWidth - viewport) : 0;
  const overflowing = distance > 1;
  const canReveal = overflowing && phase !== "finished";

  useEffect(() => () => cancelAnimation(offset), [offset]);

  const moving = useAnimatedStyle(() => ({
    transform: [{ translateX: -offset.get() }],
  }));

  function reset() {
    cancelAnimation(offset);
    offset.set(0);
    setPhase("ready");
  }

  function toggle() {
    if (phase === "running") {
      cancelAnimation(offset);
      setPhase("paused");
      return;
    }
    const duration = Math.max(
      tokens.motion.slow,
      ((distance - offset.get()) / pointsPerSecond) * 1000,
    );
    setPhase("running");
    offset.set(
      withTiming(distance, { duration, easing: Easing.linear }, (finished) => {
        if (finished) {
          scheduleOnRN(setPhase, "finished");
        }
      }),
    );
  }

  return (
    <Pressable
      testID="announcement-banner-viewport"
      accessible
      accessibilityRole={canReveal ? "button" : "text"}
      accessibilityLabel={text}
      accessibilityHint={
        canReveal
          ? phase === "running"
            ? "Mettre le défilement en pause"
            : phase === "paused"
              ? "Reprendre le défilement"
              : "Faire défiler le texte"
          : undefined
      }
      onPress={canReveal ? toggle : undefined}
      style={[styles.fullWidth, overflowing && styles.touchTarget]}
    >
      <View
        testID="announcement-banner"
        style={[styles.banner, { backgroundColor: appearance.surface }]}
      >
        <ScrollView
          horizontal
          scrollEnabled={false}
          showsHorizontalScrollIndicator={false}
          automaticallyAdjustContentInsets={false}
          contentInsetAdjustmentBehavior="never"
          pointerEvents="none"
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
          onLayout={({ nativeEvent: { layout } }) => {
            if (layout.width !== viewport) {
              setViewport(layout.width);
              reset();
            }
          }}
        >
          <Animated.Text
            numberOfLines={1}
            onLayout={({ nativeEvent: { layout } }) => {
              if (layout.width !== textWidth) {
                setTextWidth(layout.width);
                reset();
              }
            }}
            style={[styles.text, moving, { color: appearance.ink }]}
          >
            {text.replace(/\s+/gu, " ")}
          </Animated.Text>
        </ScrollView>
      </View>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  fullWidth: { width: "100%" },
  touchTarget: {
    minHeight: tokens.touch.minimum,
    justifyContent: "center",
  },
  banner: {
    width: "100%",
    minHeight: tokens.spacing["2xl"] + tokens.spacing.xs,
    justifyContent: "center",
    paddingHorizontal: tokens.spacing.screen,
    paddingVertical: tokens.spacing.xs,
  },
  text: { ...tokens.typography.label, includeFontPadding: false },
});
