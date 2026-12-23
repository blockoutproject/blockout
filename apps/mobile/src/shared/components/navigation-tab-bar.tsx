import { useEffect, useRef, useState } from "react";
import {
  Pressable,
  ScrollView,
  StyleSheet,
  type LayoutRectangle,
  type ScrollViewInstance,
} from "react-native";
import Animated, {
  interpolateColor,
  useAnimatedStyle,
  type SharedValue,
} from "react-native-reanimated";
import { SelectionIndicator } from "./selection-indicator";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { sportingIdentityFinish } from "@/shared/theme/finishes";

interface NavigationTabBarProps {
  tabs: readonly { id: string; label: string }[];
  selected: number;
  position: SharedValue<number>;
  onTabPress: (index: number) => void;
  contextColor?: string;
  variant?: "search" | "sporting";
}

/** The indicator and ink follow the same native offset; accessible selection follows settlement. */
export function NavigationTabBar({
  tabs,
  selected,
  position,
  onTabPress,
  contextColor,
  variant,
}: Readonly<NavigationTabBarProps>) {
  const { colors, membership, reducedMotion, scheme } = useTheme();
  const search = variant === "search";
  const sporting =
    variant === "sporting" && sportingIdentityFinish(scheme, contextColor);
  const selection = search
    ? { fill: colors.accentPrimary, content: colors.onAccentPrimary }
    : sporting
      ? { fill: sporting.tabFill, content: sporting.tabContent }
      : membership;
  const rail = useRef<ScrollViewInstance>(null);
  const [layouts, setLayouts] = useState<Record<string, LayoutRectangle>>({});
  const [width, setWidth] = useState(0);
  // Use the available rail width: a season picker or header actions can share this row.
  const compact =
    !!sporting || (width > 0 && width <= tokens.layout.width.compact);
  // Home's three labels need about 256 points with the usual compact padding.
  const compactInset =
    width < tokens.layout.width.narrow
      ? tokens.spacing.sm
      : tokens.layout.selection.compactTabInset;
  // A minimum gives each Search tab an equal share while wider labels can still scroll.
  const minWidth =
    search && tabs.length
      ? Math.max(
          tokens.touch.minimum,
          (width - 2 * tokens.layout.search.headerInset) / tabs.length,
        )
      : tokens.touch.minimum;
  const rectangles = tabs.map(({ id }) => layouts[id]);
  const target = rectangles[selected];
  useEffect(() => {
    if (target && width > 0) {
      rail.current?.scrollTo({
        x: Math.max(0, target.x + (target.width - width) / 2),
        animated: !reducedMotion,
      });
    }
  }, [reducedMotion, target, width]);

  const inset = tokens.layout.selection.tabVerticalInset;
  const sideInset = variant ? tokens.spacing.optical : 0;
  const indicator = useAnimatedStyle(() => {
    const page = reducedMotion ? selected : position.get();
    const index = Math.floor(page);
    const from = rectangles[index] ?? target;
    const to = rectangles[index + 1] ?? from;
    if (!from || !to) {
      return { opacity: 0 };
    }
    const fraction = page - index;
    return {
      opacity: 1,
      left: from.x + (to.x - from.x) * fraction + sideInset,
      top: from.y + (to.y - from.y) * fraction + inset,
      width: from.width + (to.width - from.width) * fraction - 2 * sideInset,
      height: from.height + (to.height - from.height) * fraction - 2 * inset,
    };
  });

  const selectionIndicator = (
    <SelectionIndicator
      radius={tokens.layout.selection.tabRadius}
      inclined={!!variant}
      style={
        target
          ? indicator
          : [styles.initialIndicator, { left: sideInset, right: sideInset }]
      }
      fill={selection.fill}
    />
  );

  return (
    <ScrollView
      horizontal
      ref={rail}
      showsHorizontalScrollIndicator={false}
      keyboardShouldPersistTaps="handled"
      contentContainerStyle={[
        styles.rail,
        search && styles.searchRail,
        sporting && styles.grow,
      ]}
      onLayout={({ nativeEvent }) => setWidth(nativeEvent.layout.width)}
    >
      {target && selectionIndicator}
      {tabs.map(({ id, label }, index) => (
        <Pressable
          key={id}
          accessibilityRole="tab"
          accessibilityLabel={label}
          accessibilityState={{ selected: selected === index }}
          onPress={() => onTabPress(index)}
          onLayout={({ nativeEvent }) => {
            const layout = nativeEvent.layout;
            setLayouts((current) => {
              const prior = current[id];
              return prior?.x === layout.x &&
                prior.y === layout.y &&
                prior.width === layout.width &&
                prior.height === layout.height
                ? current
                : { ...current, [id]: layout };
            });
          }}
          style={[
            styles.tab,
            sporting && styles.grow,
            { minWidth },
            compact && { paddingHorizontal: compactInset },
          ]}
        >
          {selected === index && !target && selectionIndicator}
          <NavigationTabLabel
            index={index}
            page={reducedMotion ? selected : position}
            focused={selected === index}
            sporting={!!sporting}
            activeColor={selection.content}
            inactiveColor={colors.secondaryText}
          >
            {label}
          </NavigationTabLabel>
        </Pressable>
      ))}
    </ScrollView>
  );
}

function NavigationTabLabel({
  index,
  page,
  focused,
  sporting,
  activeColor,
  inactiveColor,
  children,
}: Readonly<{
  index: number;
  page: number | SharedValue<number>;
  focused: boolean;
  sporting: boolean;
  activeColor: string;
  inactiveColor: string;
  children: string;
}>) {
  const appearance = useAnimatedStyle(() => ({
    color: interpolateColor(
      Math.min(
        1,
        Math.abs((typeof page === "number" ? page : page.get()) - index),
      ),
      [0, 1],
      [activeColor, inactiveColor],
    ),
  }));
  return (
    <Animated.Text
      style={[
        tokens.typography.label,
        sporting
          ? {
              fontFamily: focused
                ? tokens.typography.heading.fontFamily
                : tokens.typography.body.fontFamily,
            }
          : { fontWeight: focused ? "600" : "400" },
        appearance,
      ]}
    >
      {children}
    </Animated.Text>
  );
}

const styles = StyleSheet.create({
  rail: {
    alignItems: "center",
    flexDirection: "row",
    gap: tokens.layout.selection.gap,
    paddingHorizontal: tokens.spacing.screen,
  },
  searchRail: { gap: 0, paddingHorizontal: tokens.layout.search.headerInset },
  grow: { flexGrow: 1 },
  initialIndicator: {
    ...StyleSheet.absoluteFill,
    top: tokens.layout.selection.tabVerticalInset,
    bottom: tokens.layout.selection.tabVerticalInset,
  },
  tab: {
    alignItems: "center",
    minHeight: tokens.touch.minimum,
    borderRadius: tokens.layout.selection.tabRadius,
    paddingHorizontal: tokens.layout.selection.tabInset,
    paddingVertical: tokens.spacing.xs,
    justifyContent: "center",
  },
});
