import { ChevronRight } from "lucide-react-native";
import { useEffect, useState } from "react";
import {
  Pressable,
  StyleSheet,
  Text,
  View,
  useWindowDimensions,
} from "react-native";
import Animated, {
  cancelAnimation,
  Easing,
  ReduceMotion,
  useAnimatedStyle,
  useSharedValue,
  withDelay,
  withRepeat,
  withSequence,
  withTiming,
  type SharedValue,
} from "react-native-reanimated";
import { useAccountSession } from "@/features/accounts/current-account";
import { actionState } from "@/shared/components/action";
import { LoadingIndicator } from "@/shared/components/loading-indicator";
import { controlOpacity } from "@/shared/components/control-styles";
import { useTheme } from "@/shared/theme/theme-provider";
import { membershipColors, tokens } from "@/shared/theme/tokens";
import { canShowProOffer } from "../pro-offering";
import { usePro } from "../pro-provider";
import { useOpenProEntry } from "../use-open-pro-entry";

const benefit = "Sans coupures publicitaires entre les fiches";
const captionInterval = 3420;

/**
 * The bottom navigation owns the visibility of this entry.
 * Each eligible account owns the lifetime of its optional price caption.
 */
export function ProOffer() {
  const { state } = usePro();
  const { subject, accountId } = useAccountSession();
  if (!canShowProOffer(state)) {
    return null;
  }
  return <EligibleProOffer key={JSON.stringify([subject, accountId])} />;
}

function EligibleProOffer() {
  const { colors, scheme, reducedMotion } = useTheme();
  const { loadBannerPrice } = usePro();
  const { fontScale } = useWindowDimensions();
  const stacked = fontScale >= 1.5;
  const { open, pending } = useOpenProEntry();
  const premium = membershipColors.pro[scheme];
  const [price, setPrice] = useState<string | null>(null);
  const monthlyPrice = !reducedMotion && price ? `${price}/mois` : null;

  useEffect(() => {
    if (reducedMotion) {
      return;
    }
    let active = true;
    void loadBannerPrice().then((nextPrice) => {
      if (active) {
        setPrice(nextPrice);
      }
    });
    return () => {
      active = false;
    };
  }, [loadBannerPrice, reducedMotion]);

  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={`Blockout Pro, ${benefit}`}
      accessibilityValue={monthlyPrice ? { text: monthlyPrice } : undefined}
      {...actionState(false, pending)}
      onPress={open}
      style={({ pressed }) => [
        styles.offer,
        stacked && styles.stackedOffer,
        {
          backgroundColor: colors.surface,
          borderColor: premium.border,
          boxShadow: colors.cardShadow,
          opacity: controlOpacity(false, pressed, pending),
        },
      ]}
    >
      <Text
        style={[
          tokens.typography.label,
          styles.wordmark,
          { color: colors.text },
        ]}
      >
        Blockout <Text style={{ color: premium.text }}>Pro</Text>
      </Text>
      <View style={[styles.benefit, stacked && styles.stackedBenefit]}>
        {monthlyPrice ? (
          <RotatingCaption
            key={monthlyPrice}
            price={monthlyPrice}
            color={colors.text}
          />
        ) : (
          <Text
            style={[
              tokens.typography.label,
              styles.benefitLabel,
              { color: colors.text },
            ]}
          >
            {benefit}
          </Text>
        )}
        {pending ? (
          <LoadingIndicator color={colors.icon} style={styles.chevron} />
        ) : (
          <ChevronRight
            accessible={false}
            size={tokens.size.icon.sm}
            color={colors.icon}
          />
        )}
      </View>
    </Pressable>
  );
}

function RotatingCaption({
  price,
  color,
}: Readonly<{ price: string; color: string }>) {
  // The repeated first caption keeps the wrap visually stationary.
  const captions = [
    benefit,
    price,
    "Pour faire vivre l’app",
    price,
    "Le café du dev ☕️",
    price,
    benefit,
  ];
  const [heights, setHeights] = useState<Record<string, number>>({});
  const ready = captions.every((caption) => heights[caption] > 0);
  const height = Math.max(0, ...Object.values(heights));
  const position = useSharedValue(0);
  const transitionCount = captions.length - 1;

  useEffect(() => {
    if (!ready) {
      return;
    }
    position.set(0);
    const transition = {
      duration: tokens.motion.slow,
      easing: Easing.inOut(Easing.sin),
      reduceMotion: ReduceMotion.Never,
    };
    const steps = Array.from({ length: transitionCount }, (_, index) =>
      withDelay(
        captionInterval - transition.duration,
        withTiming(index + 1, transition),
      ),
    );
    position.set(
      withRepeat(
        withSequence(...steps, withTiming(0, { duration: 0 })),
        -1,
        false,
        undefined,
        ReduceMotion.Never,
      ),
    );
    return () => cancelAnimation(position);
  }, [position, ready, transitionCount]);

  return (
    <View
      style={[styles.captionWindow, { minHeight: height }]}
      accessibilityElementsHidden
      importantForAccessibility="no-hide-descendants"
    >
      {captions.map((caption, index) => (
        <Caption
          key={`${index}-${caption}`}
          caption={caption}
          index={index}
          color={color}
          position={position}
          onMeasure={(measured) =>
            setHeights((current) =>
              current[caption] === measured
                ? current
                : { ...current, [caption]: measured },
            )
          }
        />
      ))}
    </View>
  );
}

function Caption({
  caption,
  index,
  color,
  position,
  onMeasure,
}: Readonly<{
  caption: string;
  index: number;
  color: string;
  position: SharedValue<number>;
  onMeasure: (height: number) => void;
}>) {
  const motion = useAnimatedStyle(() => {
    const distance = Math.max(-1, Math.min(1, position.get() - index));
    return {
      opacity: 1 - Math.abs(distance),
      transform: [
        {
          translateY: distance * tokens.motion.contentReveal.initialTranslateY,
        },
      ],
    };
  });

  return (
    <Animated.View
      style={[styles.captionRow, index > 0 && StyleSheet.absoluteFill, motion]}
    >
      <Text
        onLayout={({ nativeEvent }) => onMeasure(nativeEvent.layout.height)}
        style={[tokens.typography.label, styles.benefitLabel, { color }]}
      >
        {caption}
      </Text>
    </Animated.View>
  );
}

const styles = StyleSheet.create({
  offer: {
    minHeight: tokens.touch.minimum,
    marginHorizontal: tokens.spacing.xs,
    paddingHorizontal: tokens.spacing.md,
    paddingVertical: tokens.spacing.sm,
    borderWidth: tokens.border.thin,
    borderRadius: tokens.radius.full,
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
  },
  stackedOffer: { flexDirection: "column", alignItems: "stretch" },
  wordmark: { flexShrink: 1 },
  benefit: {
    flexDirection: "row",
    flex: 1,
    alignItems: "center",
    justifyContent: "flex-end",
    gap: tokens.spacing.sm,
  },
  stackedBenefit: { flex: 0 },
  chevron: { width: tokens.size.icon.sm, height: tokens.size.icon.sm },
  benefitLabel: { flexShrink: 1, textAlign: "right" },
  captionWindow: { flex: 1, minWidth: 0, overflow: "hidden" },
  captionRow: { flexGrow: 1, justifyContent: "center" },
});
