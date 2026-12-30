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
import {
  Easing,
  ReduceMotion,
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
    <BottomContentInsetContext value={editing || !height ? 0 : height + margin}>
      <Tabs
        style={[styles.tabs, { backgroundColor: colors.canvas }]}
        options={{ backBehavior: "history" }}
      >
        <TabSlot />
        <TabList asChild>
          <NavigationCapsule
            center={center}
            guest={guest}
            onLayout={({ nativeEvent }) => setHeight(nativeEvent.layout.height)}
            style={{ marginBottom: margin, ...(editing && styles.hidden) }}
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
}

/** TabList discovers direct triggers. One native measurement includes the offer and its gap when present. */
function NavigationCapsule({
  children,
  center,
  guest,
  style,
  ...props
}: Readonly<NavigationCapsuleProps>) {
  const { colors } = useTheme();
  const [width, setWidth] = useState(0);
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
      style={[style, styles.navigation]}
    >
      <ProOffer />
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
          onLayout={({ nativeEvent }) => setWidth(nativeEvent.layout.width)}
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
              {destinations.map(({ name, icon: Icon, personal }) =>
                guest && personal ? null : (
                  <View key={name} style={styles.button}>
                    <Icon
                      accessible={false}
                      color={colors.onAccent}
                      size={tokens.size.icon.lg}
                    />
                  </View>
                ),
              )}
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
  icon: Icon,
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
        setMidpoint(x + width / 2);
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
      <Icon
        accessible={false}
        color={initial ? colors.onAccent : colors.icon}
        size={tokens.size.icon.lg}
      />
    </Pressable>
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
