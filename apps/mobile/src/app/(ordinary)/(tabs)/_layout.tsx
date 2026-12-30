import { useLayoutEffect, useState, type ComponentPropsWithRef } from "react";
import { useRoute, useRouter } from "expo-router";
import {
  findFocusedRoute,
  useNavigationState,
} from "expo-router/react-navigation";
import {
  Tabs,
  TabList,
  TabSlot,
  TabTrigger,
  type TabTriggerSlotProps,
} from "expo-router/ui";
import {
  Bookmark,
  House,
  Search,
  UserRound,
  type LucideIcon,
} from "lucide-react-native";
import { Pressable, StyleSheet, View } from "react-native";
import Animated, {
  Easing,
  ReduceMotion,
  useAnimatedStyle,
  useDerivedValue,
  useSharedValue,
  withTiming,
  type SharedValue,
} from "react-native-reanimated";
import {
  SafeAreaView,
  useSafeAreaInsets,
} from "react-native-safe-area-context";
import { useAccountSession } from "@/features/accounts/current-account";
import { ProOffer } from "@/features/pro";
import { BottomContentInsetContext } from "@/shared/components/bottom-content-inset";
import {
  SelectionIndicator,
  selectionSurface,
} from "@/shared/components/selection-indicator";
import { homeHref } from "@/shared/native/home-href";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

const capsule = tokens.layout.capsule;
const destinations = [
  {
    name: "index",
    href: homeHref,
    label: "Accueil",
    icon: House,
    personal: true,
  },
  {
    name: "search",
    href: "/search",
    label: "Rechercher",
    icon: Search,
    personal: false,
  },
  {
    name: "following",
    href: "/following",
    label: "Suivis",
    icon: Bookmark,
    personal: true,
  },
  {
    name: "profile",
    href: "/profile",
    label: "Profil",
    icon: UserRound,
    personal: false,
  },
] as const;

/** The editor owns its safe area. Native presentations cover the retained bar without changing its clearance. */
export default function TabsLayout() {
  const guest = !useAccountSession().subject;
  const { colors } = useTheme();
  const { bottom } = useSafeAreaInsets();
  const { key } = useRoute();
  const editing = useNavigationState((state) => {
    const tabs = state.routes.find((route) => route.key === key);
    return tabs?.state && findFocusedRoute(tabs.state)?.name === "(forms)/edit";
  });
  const [height, setHeight] = useState(0);
  const center = useSharedValue<number | null>(null);
  const margin = bottom + tokens.spacing.sm;
  return (
    <BottomContentInsetContext value={height ? height + margin : 0}>
      <Tabs
        style={[styles.tabs, { backgroundColor: colors.canvas }]}
        options={{ backBehavior: "history" }}
      >
        <TabSlot />
        <TabList asChild>
          <NavigationCapsule
            center={center}
            guest={guest}
            editing={!!editing}
            onLayout={({ nativeEvent: { layout } }) => {
              if (layout.height > 0) {
                setHeight(layout.height);
              }
            }}
            style={{ marginBottom: margin }}
          >
            {destinations.map(({ name, href, label, icon, personal }) => (
              <TabTrigger key={name} name={name} href={href} asChild>
                <TabButton
                  label={label}
                  icon={icon}
                  hidden={guest && personal}
                  center={center}
                />
              </TabTrigger>
            ))}
          </NavigationCapsule>
        </TabList>
      </Tabs>
    </BottomContentInsetContext>
  );
}

interface NavigationCapsuleProps extends ComponentPropsWithRef<typeof View> {
  center: SharedValue<number | null>;
  guest: boolean;
  editing: boolean;
}

/** TabList discovers direct triggers. One native measurement includes the offer and its gap when present. */
function NavigationCapsule({
  children,
  center,
  guest,
  editing,
  style,
  ...props
}: Readonly<NavigationCapsuleProps>) {
  const { colors } = useTheme();
  const [width, setWidth] = useState(0);
  const visible = guest
    ? destinations.filter(({ personal }) => !personal)
    : destinations;
  const bounds = useDerivedValue(() => {
    const x = center.get();
    return {
      left: x === null ? 0 : x - capsule.indicatorWidth / 2,
      width: x === null ? 0 : capsule.indicatorWidth,
    };
  });
  return (
    <SafeAreaView
      {...props}
      pointerEvents="box-none"
      mode="margin"
      edges={{ left: "additive", right: "additive" }}
      style={[style, styles.navigation, editing && styles.hidden]}
    >
      {!editing && <ProOffer />}
      <View
        style={[
          styles.capsule,
          {
            backgroundColor: colors.surface,
            borderColor: colors.border,
            boxShadow: colors.capsuleShadow,
            width: guest ? capsule.guestWidth : capsule.width,
          },
        ]}
      >
        <View
          style={styles.row}
          onLayout={({ nativeEvent: { layout } }) => {
            if (layout.width > 0) {
              setWidth(layout.width);
            }
          }}
        >
          {children}
          <SelectionIndicator
            bounds={bounds}
            style={[
              styles.indicator,
              { backgroundColor: colors.accentPrimary },
            ]}
          >
            <View style={[styles.row, styles.icons, { width }]}>
              {visible.map(({ name, icon }, index) => (
                <View key={name} style={styles.button}>
                  <TabIcon
                    icon={icon}
                    color={colors.onAccent}
                    center={center}
                    midpoint={(width * (index + 0.5)) / visible.length}
                  />
                </View>
              ))}
            </View>
          </SelectionIndicator>
        </View>
      </View>
    </SafeAreaView>
  );
}

interface TabButtonProps extends Omit<TabTriggerSlotProps, "ref" | "style"> {
  style?: ComponentPropsWithRef<typeof View>["style"];
  ref?: ComponentPropsWithRef<typeof Pressable>["ref"];
  label: string;
  icon: LucideIcon;
  hidden?: boolean;
  center: SharedValue<number | null>;
}

/** Expo owns selection. Reselect returns to the exact root even after an unanchored warm link. */
function TabButton({
  label,
  icon,
  hidden,
  isFocused,
  style,
  onLayout,
  center,
  ...props
}: Readonly<TabButtonProps>) {
  const router = useRouter();
  const { colors, reducedMotion } = useTheme();
  const [midpoint, setMidpoint] = useState<number | null>(null);
  const initial = isFocused && midpoint === null;
  useLayoutEffect(() => {
    if (isFocused && !hidden && midpoint !== null) {
      center.set(
        reducedMotion || center.get() === null
          ? midpoint
          : withTiming(midpoint, {
              duration: tokens.motion.compact.duration,
              easing: Easing.out(Easing.cubic),
              reduceMotion: ReduceMotion.Never,
            }),
      );
    }
  }, [center, hidden, isFocused, midpoint, reducedMotion]);
  return (
    <Pressable
      {...props}
      onPress={(event) => {
        if (isFocused) {
          // Router strips group segments from its slot href. Home needs the qualified root.
          router.dismissTo(
            !props.href || props.href === "/" ? homeHref : props.href,
          );
        } else {
          props.onPress?.(event);
        }
      }}
      accessibilityRole="button"
      accessibilityState={{ selected: isFocused }}
      accessibilityLabel={label}
      onLayout={(event) => {
        onLayout?.(event);
        const { x, width } = event.nativeEvent.layout;
        // Opening the editor can give the hidden bar a zero-sized layout.
        if (width > 0) {
          setMidpoint(x + width / 2);
        }
      }}
      style={[style, styles.button, hidden && styles.hidden]}
    >
      {initial && (
        <View
          style={[
            selectionSurface,
            styles.indicator,
            { backgroundColor: colors.accentPrimary },
          ]}
        />
      )}
      <TabIcon
        icon={icon}
        color={initial ? colors.onAccent : colors.icon}
        center={center}
        midpoint={midpoint}
      />
    </Pressable>
  );
}

/** Both inks follow the same moving surface, including when a press crosses another tab. */
function TabIcon({
  icon: Icon,
  color,
  center,
  midpoint,
}: Readonly<{
  icon: LucideIcon;
  color: string;
  center: SharedValue<number | null>;
  midpoint: number | null;
}>) {
  const motion = useAnimatedStyle(() => {
    const x = center.get();
    const focus =
      x === null || midpoint === null
        ? 0
        : Math.max(0, 1 - Math.abs(x - midpoint) / capsule.indicatorWidth);
    return {
      transform: [
        { scale: 1 + focus * (tokens.motion.navigation.iconScale - 1) },
        { translateY: -focus * tokens.motion.navigation.iconLift },
      ],
    };
  });
  return (
    <Animated.View style={motion}>
      <Icon accessible={false} color={color} size={tokens.size.icon.lg} />
    </Animated.View>
  );
}

const styles = StyleSheet.create({
  tabs: { flex: 1 },
  navigation: {
    position: "absolute",
    left: 0,
    right: 0,
    bottom: 0,
    zIndex: 1,
    flexDirection: "column",
    paddingHorizontal: tokens.spacing.md,
    gap: tokens.spacing.sm,
  },
  capsule: {
    alignSelf: "center",
    maxWidth: "100%",
    paddingVertical: tokens.spacing.xs - tokens.border.thin,
    paddingHorizontal: tokens.spacing.sm - tokens.border.thin,
    borderWidth: tokens.border.thin,
    borderRadius: tokens.radius.full,
  },
  row: {
    flexDirection: "row",
    alignItems: "center",
  },
  indicator: {
    width: capsule.indicatorWidth,
    height: tokens.layout.selection.tabIndicatorHeight,
  },
  icons: {
    transform: tokens.counterSlant,
  },
  button: {
    flex: 1,
    minHeight: tokens.size.control.default,
    alignItems: "center",
    justifyContent: "center",
  },
  hidden: { display: "none" },
});
