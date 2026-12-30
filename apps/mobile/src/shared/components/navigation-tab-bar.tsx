import { useEffect, useRef, useState } from "react";
import {
  PixelRatio,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  View,
  type LayoutRectangle,
  type ScrollViewInstance,
} from "react-native";
import Animated, {
  useAnimatedStyle,
  useDerivedValue,
  type SharedValue,
} from "react-native-reanimated";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { solidForeground } from "@/shared/theme/solid-foreground";

interface NavigationTabBarProps {
  tabs: readonly { id: string; label: string }[];
  selected: number;
  position: SharedValue<number>;
  onTabPress: (index: number) => void;
  contextColor?: string;
  edgeInset?: number;
}

/** The indicator and ink follow the native offset. Accessible selection follows settlement. */
export function NavigationTabBar({
  tabs,
  selected,
  position,
  onTabPress,
  contextColor,
  edgeInset = tokens.spacing.screen,
}: Readonly<NavigationTabBarProps>) {
  const { colors, reducedMotion } = useTheme();
  const primary = contextColor ?? colors.accentPrimary;
  const onAction = contextColor
    ? solidForeground(contextColor)
    : colors.onAccent;
  const selection = [styles.indicator, { backgroundColor: primary }];
  const rail = useRef<ScrollViewInstance>(null);
  const [layouts, setLayouts] = useState<Record<string, LayoutRectangle>>({});
  const [labelWidths, setLabelWidths] = useState<Record<string, number>>({});
  const [width, setWidth] = useState(0);
  // When equal cells would crowd a label, share spare space from each natural width.
  const share = (width - 2 * edgeInset) / tabs.length;
  const equal =
    share >= tokens.touch.minimum &&
    tabs.every(
      ({ id }) =>
        (labelWidths[id] ?? 0) + 2 * tokens.layout.selection.tabInset <= share,
    );
  const rectangles = tabs.map(({ id }) => layouts[id]);
  const last = rectangles[rectangles.length - 1];
  const scrollable =
    width > 0 &&
    !!last &&
    PixelRatio.getPixelSizeForLayoutSize(
      last.x + last.width + edgeInset - width,
    ) > 1;
  const target = rectangles[selected];
  useEffect(() => {
    if (target && scrollable) {
      // Start an oversized label at its first word and let the user scroll to the rest.
      const inset = Math.max(edgeInset, (width - target.width) / 2);
      rail.current?.scrollTo({
        x: Math.max(0, target.x - inset),
        animated: !reducedMotion,
      });
    }
  }, [edgeInset, reducedMotion, scrollable, target, width]);

  const bounds = useDerivedValue(() => {
    const page = reducedMotion ? selected : position.get();
    const index = Math.floor(page);
    const from = rectangles[index] ?? target;
    if (!from) {
      return { left: 0, width: 0 };
    }
    const to = rectangles[index + 1] ?? from;
    const fraction = page - index;
    return {
      left: from.x + (to.x - from.x) * fraction + tokens.spacing.optical,
      width:
        from.width +
        (to.width - from.width) * fraction -
        2 * tokens.spacing.optical,
    };
  });
  const indicator = useAnimatedStyle(() => bounds.get());
  // Clip the active ink to the moving fill. A single interpolated color
  // cannot contrast with both backgrounds when the edge crosses a word.
  const activeInk = useAnimatedStyle(() => ({ left: -bounds.get().left }));

  return (
    <ScrollView
      horizontal
      ref={rail}
      scrollEnabled={scrollable}
      showsHorizontalScrollIndicator={false}
      keyboardShouldPersistTaps="handled"
      contentContainerStyle={{ flexGrow: 1, paddingHorizontal: edgeInset }}
      onLayout={({ nativeEvent }) => setWidth(nativeEvent.layout.width)}
    >
      {tabs.map(({ id, label }, index) => {
        const initial = selected === index && !target;
        return (
          <Pressable
            key={id}
            accessibilityRole="tab"
            accessibilityLabel={label}
            accessibilityState={{ selected: selected === index }}
            onPress={() => onTabPress(index)}
            onLayout={({ nativeEvent: { layout } }) => {
              setLayouts((current) => {
                const prior = current[id];
                return prior?.x === layout.x && prior.width === layout.width
                  ? current
                  : { ...current, [id]: layout };
              });
            }}
            style={[styles.tab, equal && { minWidth: share }]}
          >
            {initial && <View style={[selection, styles.initial]} />}
            <Text
              numberOfLines={1}
              onLayout={({ nativeEvent: { layout } }) => {
                const measured = layout.width;
                setLabelWidths((current) =>
                  current[id] === measured
                    ? current
                    : { ...current, [id]: measured },
                );
              }}
              style={[
                styles.label,
                styles.slanted,
                { color: initial ? onAction : colors.secondaryText },
              ]}
            >
              {label}
            </Text>
          </Pressable>
        );
      })}
      {target && (
        <Animated.View
          aria-hidden
          pointerEvents="none"
          style={[selection, indicator]}
        >
          <Animated.View style={[styles.activeInk, activeInk]}>
            {tabs.map(({ id, label }) => {
              const rect = layouts[id];
              if (!rect) {
                return null;
              }
              return (
                <Text
                  key={id}
                  numberOfLines={1}
                  style={[
                    styles.label,
                    styles.activeLabel,
                    { color: onAction, left: rect.x, width: rect.width },
                  ]}
                >
                  {label}
                </Text>
              );
            })}
          </Animated.View>
        </Animated.View>
      )}
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  tab: {
    flexGrow: 1,
    minWidth: tokens.touch.minimum,
    minHeight: tokens.touch.minimum,
    paddingHorizontal: tokens.layout.selection.tabInset,
    paddingVertical: tokens.spacing.xs,
    alignItems: "center",
    justifyContent: "center",
  },
  label: {
    ...tokens.typography.tab,
    textAlign: "center",
  },
  slanted: { transform: tokens.slant },
  indicator: {
    position: "absolute",
    top: tokens.layout.selection.tabVerticalInset,
    bottom: tokens.layout.selection.tabVerticalInset,
    borderRadius: tokens.layout.selection.tabRadius,
    transform: tokens.slant,
    overflow: "hidden",
  },
  initial: { left: tokens.spacing.optical, right: tokens.spacing.optical },
  activeInk: { ...StyleSheet.absoluteFill, justifyContent: "center" },
  activeLabel: { position: "absolute" },
});
