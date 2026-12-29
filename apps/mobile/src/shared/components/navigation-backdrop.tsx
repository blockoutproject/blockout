import { BlurTargetView, BlurView } from "expo-blur";
import {
  createContext,
  useContext,
  useRef,
  useState,
  type ReactElement,
  type ReactNode,
} from "react";
import { Platform, StyleSheet, View, type ViewInstance } from "react-native";
import Animated, {
  clamp,
  useAnimatedProps,
  useAnimatedStyle,
  useDerivedValue,
  useSharedValue,
  type SharedValue,
} from "react-native-reanimated";
import { ScrollViewMarker } from "react-native-screens/experimental";
import { PageScrollContext } from "./page-scroll-binding";
import { stackScreenOptions } from "@/shared/native/stack-screen-options";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

/** Page publishes the native top inset when its chrome extends behind the status bar. */
export const NavigationSafeAreaContext = createContext(0);

/** UIKit can own the soft edge from iOS 26, including on replacement scrollers. */
export const supportsScrollEdge =
  Platform.OS === "ios" && Number.parseInt(Platform.Version, 10) >= 26;

/** Apply the Stack edge policy when an iOS scroller mounts after the screen attaches. */
export function NavigationScrollMarker({
  children,
}: Readonly<{ children: ReactElement }>) {
  const page = useContext(PageScrollContext);
  if (!supportsScrollEdge) {
    return children;
  }
  return (
    <ScrollViewMarker
      style={styles.fill}
      scrollEdgeEffects={
        page?.scrollEdgeEffects ?? stackScreenOptions.scrollEdgeEffects
      }
    >
      {children}
    </ScrollViewMarker>
  );
}

const AnimatedBlurView = Animated.createAnimatedComponent(BlurView);
const supportsBlur =
  Platform.OS !== "android" || Number(Platform.Version) >= 31;

/** One continuous background for a fixed toolbar, its search field and any tab rail. */
export function ToolbarBackdrop({
  children,
  height,
  offset,
}: Readonly<{
  children: ReactNode;
  height: number;
  offset: Pick<SharedValue<number>, "get">;
}>) {
  const { scheme } = useTheme();
  const target = useRef<ViewInstance>(null);
  const progress = useDerivedValue(() =>
    clamp(offset.get() / tokens.layout.header, 0, 1),
  );
  // UIKit requires full ancestor alpha. Only the older Android fallback fades as a view.
  const reveal = useAnimatedStyle(() => ({
    opacity: supportsBlur ? Number(progress.get() > 0) : progress.get(),
  }));
  const material = useAnimatedProps(() => ({
    intensity: Math.max(
      1,
      progress.get() * tokens.blur.navigation.headerIntensity,
    ),
  }));
  return (
    <>
      <BlurTargetView ref={target} style={styles.fill}>
        {children}
      </BlurTargetView>
      <Animated.View
        pointerEvents="none"
        style={[
          styles.header,
          { height },
          !supportsBlur && {
            backgroundColor: tokens.blur.navigation.headerVeil[scheme],
          },
          reveal,
        ]}
      >
        {supportsBlur && (
          <AnimatedBlurView
            blurTarget={target}
            blurMethod="dimezisBlurViewSdk31Plus"
            tint={tokens.blur.navigation.headerTint[scheme]}
            animatedProps={material}
            blurReductionFactor={tokens.blur.navigation.androidReduction}
            style={StyleSheet.absoluteFill}
          />
        )}
      </Animated.View>
    </>
  );
}

/** Ordinary pages render their scroll content below an independently measured, pinned header. */
export function PageViewport({
  header,
  children,
  headerMinHeight = tokens.layout.header,
  blurHeader = false,
}: Readonly<{
  header: ReactNode;
  children: ReactNode;
  headerMinHeight?: number;
  blurHeader?: boolean;
}>) {
  const { colors } = useTheme();
  const top = useContext(NavigationSafeAreaContext);
  const scrollOffset = useSharedValue(0);
  const [height, setHeight] = useState(headerMinHeight);
  const contentInset = top + height;
  return (
    <View style={styles.fill}>
      <PageScrollContext value={{ offset: scrollOffset, contentInset }}>
        {blurHeader ? (
          <ToolbarBackdrop offset={scrollOffset} height={contentInset}>
            {children}
          </ToolbarBackdrop>
        ) : (
          children
        )}
        <View
          style={[
            styles.header,
            {
              backgroundColor: blurHeader ? undefined : colors.canvas,
              paddingTop: top,
              minHeight: top + headerMinHeight,
            },
          ]}
          onLayout={({ nativeEvent }) =>
            setHeight(nativeEvent.layout.height - top)
          }
        >
          {header}
        </View>
      </PageScrollContext>
    </View>
  );
}

const styles = StyleSheet.create({
  fill: { flex: 1 },
  header: { position: "absolute", top: 0, left: 0, right: 0 },
});
