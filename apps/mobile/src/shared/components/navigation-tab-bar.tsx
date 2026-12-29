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
import { neutralContext, tokens } from "@/shared/theme/tokens";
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
  const { colors, scheme, reducedMotion } = useTheme();
  const { primary, onAction } = contextColor
    ? { primary: contextColor, onAction: solidForeground(contextColor) }
    : neutralContext[scheme];
  const selection = [styles.indicator, { backgroundColor: primary }];
  const rail = useRef<ScrollViewInstance>(null);
  const [layouts, setLayouts] = useState<Record<string, LayoutRectangle>>({});
  const [width, setWidth] = useState(0);
  // A label can outgrow its equal share without shrinking its neighbors.
  const minWidth = Math.max(
    tokens.touch.minimum,
    (width - 2 * edgeInset) / tabs.length,
  );
  const rectangles = tabs.map(({ id }) => layouts[id]);
  const last = rectangles[rectangles.length - 1];
  const scrollable =
    width > 0 &&
    !!last &&
    PixelRatio.roundToNearestPixel(last.x + last.width + edgeInset - width) > 0;
  const target = rectangles[selected];
  useEffect(() => {
    if (target && scrollable) {
      rail.current?.scrollTo({
        x: Math.max(0, target.x + (target.width - width) / 2),
        animated: !reducedMotion,
      });
    }
  }, [reducedMotion, scrollable, target, width]);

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
      contentContainerStyle={{ paddingHorizontal: edgeInset }}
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
            style={[styles.tab, { minWidth }]}
          >
            {initial && <View style={[selection, styles.initial]} />}
            <Text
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
    minHeight: tokens.touch.minimum,
    paddingVertical: tokens.spacing.xs,
    justifyContent: "center",
  },
  label: {
    ...tokens.typography.tab,
    paddingHorizontal: tokens.layout.selection.tabInset,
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
