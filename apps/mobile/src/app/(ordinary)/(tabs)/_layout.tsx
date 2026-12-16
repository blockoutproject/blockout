import { homeHref } from "@/shared/native/home-href";
import {
  useLayoutEffect,
  useRef,
  useState,
  type ComponentPropsWithRef,
  type RefObject,
} from "react";
import { BlurTargetView, BlurView } from "expo-blur";
import { useRoute, useRouter } from "expo-router";
import {
  findFocusedRoute,
  useNavigationState,
} from "expo-router/react-navigation";
import {
  Pressable,
  StyleSheet,
  View,
  useWindowDimensions,
  type LayoutRectangle,
  type ViewInstance,
} from "react-native";
import Animated, {
  Easing,
  ReduceMotion,
  contrastColor,
  interpolateColor,
  useAnimatedStyle,
  useDerivedValue,
  useSharedValue,
  withTiming,
  type DerivedValue,
  type SharedValue,
} from "react-native-reanimated";
import {
  Tabs,
  TabList,
  TabSlot,
  TabTrigger,
  type TabTriggerSlotProps,
} from "expo-router/ui";
import {
  Bell,
  House,
  Search,
  UserRound,
  type LucideIcon,
} from "lucide-react-native";
import {
  SafeAreaView,
  useSafeAreaInsets,
} from "react-native-safe-area-context";
import { useAccountSession } from "@/features/accounts/current-account";
import { useTheme } from "@/shared/theme/theme-provider";
import { accentGradient } from "@/shared/theme/finishes";
import { tokens } from "@/shared/theme/tokens";
import { SelectionIndicator } from "@/shared/components/selection-indicator";
import {
  NavigationAccentContext,
  type NavigationAccentSelection,
} from "@/shared/components/navigation-accent";
import { BottomContentInsetContext } from "@/shared/components/bottom-content-inset";
import { ProOffer } from "@/features/pro";

type SelectionLayout = SharedValue<LayoutRectangle | undefined>;

interface TabSelection {
  layout: SelectionLayout;
  light: string;
  dark: string;
  lightMix: DerivedValue<number>;
  initialFill: string;
}

/** Native presentations cover the retained capsule; its measured clearance keeps the presenting page stable. */
export default function TabsLayout() {
  const session = useAccountSession();
  const { colors, membership, reducedMotion } = useTheme();
  const insets = useSafeAreaInsets();
  const { fontScale } = useWindowDimensions();
  const selectionLayout = useSharedValue<LayoutRectangle | undefined>(
    undefined,
  );
  const { key: tabsRouteKey } = useRoute();
  const selectedTabRoute = useNavigationState((state) => {
    // A native presentation can own focus while this tab tree remains underneath.
    const tabs = state.routes.find((route) => route.key === tabsRouteKey);
    return tabs?.state ? findFocusedRoute(tabs.state) : tabs;
  });
  const selectedRouteKey = selectedTabRoute?.key;
  const navigationVisible = selectedTabRoute?.name !== "(forms)/edit";
  const [accent, setAccent] = useState<NavigationAccentSelection>();
  const currentAccent =
    accent?.routeKey === selectedRouteKey ? accent : undefined;
  const { fill, content } = currentAccent ?? membership;
  const hasAccent = !!currentAccent;
  const fillDuration = hasAccent
    ? tokens.motion.navigation.accentEntryDuration
    : tokens.motion.navigation.accentReturnDuration;
  const animatedFill = useDerivedValue(() =>
    reducedMotion
      ? fill
      : withTiming(fill, {
          duration: fillDuration,
          easing: Easing.inOut(Easing.quad),
          reduceMotion: ReduceMotion.Never,
        }),
  );
  const lightTarget = contrastColor(fill) === "white";
  // On return, the visible fill sets the ink target only when it crosses the contrast threshold.
  const lightInkTarget = useDerivedValue(() =>
    hasAccent || reducedMotion
      ? lightTarget
      : contrastColor(animatedFill.value) === "white",
  );
  const lightMix = useDerivedValue<number>(() => {
    const target = lightInkTarget.value ? 1 : 0;
    return reducedMotion
      ? target
      : withTiming(target, {
          duration: hasAccent
            ? fillDuration
            : tokens.motion.navigation.accentReturnInkDuration,
          easing: hasAccent
            ? Easing.in(Easing.cubic)
            : Easing.inOut(Easing.quad),
          reduceMotion: ReduceMotion.Never,
        });
  });
  const selection = {
    layout: selectionLayout,
    light: lightTarget ? content : "#FFFFFF",
    dark: lightTarget ? "#000000" : content,
    lightMix,
    initialFill: fill,
  };
  const [navigationHeight, setNavigationHeight] = useState(0);
  const target = useRef<ViewInstance>(null);
  const guest = session.status === "guest";
  const columns =
    fontScale >= 1.5 && !guest ? styles.twoColumns : styles.oneRow;
  return (
    <BottomContentInsetContext
      value={
        navigationVisible && navigationHeight > 0
          ? navigationHeight + insets.bottom + tokens.spacing.sm
          : 0
      }
    >
      <Tabs
        style={[styles.tabs, { backgroundColor: colors.canvas }]}
        options={{ backBehavior: "history" }}
      >
        <BlurTargetView ref={target} style={styles.tabs}>
          <NavigationAccentContext value={{ selectedRouteKey, setAccent }}>
            <TabSlot />
          </NavigationAccentContext>
        </BlurTargetView>
        <TabList asChild>
          <NavigationCapsule
            target={target}
            onLayout={({ nativeEvent }) => {
              if (nativeEvent.layout.height > 0) {
                setNavigationHeight(nativeEvent.layout.height);
              }
            }}
            selectionLayout={selectionLayout}
            selectedFill={fill}
            animatedFill={animatedFill}
            style={{
              // Hide the group without unregistering Expo Router's tab triggers.
              ...(!navigationVisible && styles.hidden),
              marginBottom: insets.bottom + tokens.spacing.sm,
              marginHorizontal:
                fontScale >= 1.5 ? tokens.spacing.lg : tokens.spacing.sm,
            }}
          >
            <TabTrigger name="index" href={homeHref} asChild>
              <TabButton
                label="Accueil"
                selection={selection}
                icon={House}
                hidden={guest}
                style={columns}
              />
            </TabTrigger>
            <TabTrigger name="search" href="/search" asChild>
              <TabButton
                label="Rechercher"
                selection={selection}
                icon={Search}
                style={columns}
              />
            </TabTrigger>
            <TabTrigger name="notifications" href="/notifications" asChild>
              <TabButton
                label="Notifications"
                selection={selection}
                icon={Bell}
                hidden={guest}
                style={columns}
              />
            </TabTrigger>
            <TabTrigger name="profile" href="/profile" asChild>
              <TabButton
                label="Profil"
                selection={selection}
                icon={UserRound}
                style={columns}
              />
            </TabTrigger>
          </NavigationCapsule>
        </TabList>
      </Tabs>
    </BottomContentInsetContext>
  );
}

/** TabList's public slot retains direct trigger discovery while the full floating group owns measurement. */
interface NavigationCapsuleProps extends ComponentPropsWithRef<typeof View> {
  target: RefObject<ViewInstance | null>;
  selectionLayout: SelectionLayout;
  selectedFill: string;
  animatedFill: DerivedValue<string>;
}

/** Keeps the eligible Pro offer above the capsule inside one visibility, measurement and safe-area owner. */
function NavigationCapsule({
  children,
  selectionLayout,
  selectedFill,
  animatedFill,
  target,
  style,
  ...props
}: Readonly<NavigationCapsuleProps>) {
  const { scheme, colors, membership, proAccent, reducedMotion } = useTheme();
  const indicatorFrame = useAnimatedStyle(() => {
    const layout = selectionLayout.get();
    if (!layout) {
      return { opacity: 0 };
    }
    const transition = {
      duration: reducedMotion ? 0 : tokens.motion.compact.duration,
      easing: Easing.out(Easing.cubic),
      reduceMotion: ReduceMotion.Never,
    };
    return {
      opacity: 1,
      transform: [
        { translateX: withTiming(layout.x, transition) },
        { translateY: withTiming(layout.y, transition) },
      ],
      width: withTiming(layout.width, transition),
      height: withTiming(layout.height, transition),
    };
  });
  return (
    <SafeAreaView
      {...props}
      mode="margin"
      edges={{ left: "additive", right: "additive" }}
      style={[style, styles.navigation]}
    >
      <ProOffer />
      <View style={[styles.capsule, { boxShadow: colors.capsuleShadow }]}>
        <BlurView
          pointerEvents="none"
          blurTarget={target}
          blurMethod="dimezisBlurView"
          tint={tokens.blur.navigation.tint[scheme]}
          intensity={tokens.blur.navigation.intensity}
          blurReductionFactor={tokens.blur.navigation.androidReduction}
          style={StyleSheet.absoluteFill}
        />
        <View
          accessible={false}
          pointerEvents="none"
          style={[
            styles.capsuleSurface,
            colors.capsule,
            proAccent && {
              boxShadow: `inset 0px 0px 0px ${tokens.border.thin}px ${membership.border}`,
            },
          ]}
        />
        <View style={styles.row}>
          <SelectionIndicator
            style={indicatorFrame}
            fill={selectedFill}
            animatedFill={animatedFill}
          />
          {children}
        </View>
      </View>
    </SafeAreaView>
  );
}

/** Router supplies the exact root and current focus; hidden personal entries retain their route definitions. */
interface TabButtonProps extends Omit<TabTriggerSlotProps, "ref"> {
  /** React Native 0.88 supplies the host-element ref type for Router's asChild forwarding. */
  ref?: ComponentPropsWithRef<typeof Pressable>["ref"];
  label: string;
  icon: LucideIcon;
  hidden?: boolean;
  selection: TabSelection;
  style: ComponentPropsWithRef<typeof View>["style"];
}

/** Reselecting reaches the exact root even after an unanchored warm link; other presses keep Router's tab switching. */
function TabButton({
  label,
  icon: Icon,
  hidden = false,
  isFocused,
  style,
  onLayout,
  selection: { layout: selectionLayout, light, dark, lightMix, initialFill },
  ...props
}: Readonly<TabButtonProps>) {
  const router = useRouter();
  const { colors, reducedMotion } = useTheme();
  const [layout, setLayout] = useState<LayoutRectangle>();
  // Expo owns focus. Publish its measured destination without rendering the tab tree again.
  useLayoutEffect(() => {
    if (isFocused) {
      selectionLayout.set(hidden ? undefined : layout);
    }
  }, [isFocused, hidden, layout, selectionLayout]);
  const focus = useDerivedValue(() =>
    withTiming(isFocused ? 1 : 0, {
      duration: reducedMotion ? 0 : tokens.motion.compact.duration,
      easing: Easing.out(Easing.cubic),
      reduceMotion: ReduceMotion.Never,
    }),
  );
  const labelStyle = useAnimatedStyle(() => ({
    color: interpolateColor(
      focus.value,
      [0, 1],
      [colors.text, interpolateColor(lightMix.value, [0, 1], [dark, light])],
    ),
  }));
  const iconStyle = useAnimatedStyle(() => ({
    transform: [
      { scale: 1 + focus.value * (tokens.motion.navigation.iconScale - 1) },
      { translateY: -focus.value * tokens.motion.navigation.iconLift },
    ],
  }));
  const inactiveStyle = useAnimatedStyle(() => ({ opacity: 1 - focus.value }));
  const lightStyle = useAnimatedStyle(() => ({
    opacity: focus.value * lightMix.value,
  }));
  const darkStyle = useAnimatedStyle(() => ({
    opacity: focus.value * (1 - lightMix.value),
  }));
  return (
    <Pressable
      {...props}
      onPress={(event) => {
        if (isFocused && props.href) {
          router.dismissTo(props.href);
        } else {
          props.onPress?.(event);
        }
      }}
      accessibilityRole="button"
      accessibilityState={{ selected: isFocused }}
      accessibilityLabel={label}
      onLayout={(event) => {
        onLayout?.(event);
        const next = event.nativeEvent.layout;
        setLayout((current) =>
          current?.x === next.x &&
          current.y === next.y &&
          current.width === next.width &&
          current.height === next.height
            ? current
            : next,
        );
      }}
      style={[
        style,
        // Router sizing survives; this composition owns vertical icon/label alignment.
        styles.button,
        isFocused &&
          !layout && {
            backgroundColor: initialFill,
            backgroundImage: accentGradient(initialFill),
          },
        hidden && styles.hidden,
      ]}
    >
      <Animated.View style={[styles.icon, iconStyle]}>
        <Animated.View style={inactiveStyle}>
          <Icon
            accessible={false}
            color={colors.icon}
            size={tokens.size.icon.lg}
          />
        </Animated.View>
        <Animated.View style={[StyleSheet.absoluteFill, lightStyle]}>
          <Icon accessible={false} color={light} size={tokens.size.icon.lg} />
        </Animated.View>
        <Animated.View style={[StyleSheet.absoluteFill, darkStyle]}>
          <Icon accessible={false} color={dark} size={tokens.size.icon.lg} />
        </Animated.View>
      </Animated.View>
      <Animated.Text
        adjustsFontSizeToFit
        numberOfLines={1}
        style={[styles.label, labelStyle]}
      >
        {label}
      </Animated.Text>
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
    gap: tokens.spacing.sm,
  },
  capsule: {
    flexDirection: "column",
    padding: tokens.spacing.xs + tokens.border.thin,
    borderRadius: tokens.radius.panel,
    overflow: "hidden",
  },
  capsuleSurface: {
    ...StyleSheet.absoluteFill,
    borderRadius: tokens.radius.panel,
  },
  row: {
    flexDirection: "row",
    flexWrap: "wrap",
    alignItems: "stretch",
    gap: tokens.spacing.xs,
  },
  button: {
    flexDirection: "column",
    minHeight: 56,
    alignItems: "center",
    justifyContent: "center",
    gap: tokens.spacing.optical,
    paddingVertical: tokens.spacing.sm,
    paddingHorizontal: tokens.spacing.xs,
    borderRadius: tokens.layout.selection.capsuleRadius,
  },
  oneRow: { flexGrow: 1, flexBasis: 0 },
  twoColumns: { flexGrow: 1, flexBasis: "45%" },
  hidden: { display: "none" },
  icon: { width: tokens.size.icon.lg, height: tokens.size.icon.lg },
  label: {
    ...tokens.typography.navigationLabel,
    maxWidth: "100%",
    textAlign: "center",
  },
});
