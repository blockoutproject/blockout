import {
  createContext,
  useContext,
  useState,
  type ReactElement,
  type ReactNode,
} from "react";
import { Platform, StyleSheet, View } from "react-native";
import { useSharedValue } from "react-native-reanimated";
import {
  ScrollViewMarker,
  type ScrollViewMarkerProps,
} from "react-native-screens/experimental";
import { PageScrollContext } from "./page-scroll-binding";
import { stackScreenOptions } from "@/shared/native/stack-screen-options";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

/** Page publishes the native top inset when its chrome extends behind the status bar. */
export const NavigationSafeAreaContext = createContext(0);

/** UIKit can own the soft edge from iOS 26, including on replacement scrollers. */
export const supportsScrollEdge =
  Platform.OS === "ios" && Number.parseInt(Platform.Version, 10) >= 26;

export const NavigationEdgeContext = createContext<
  ScrollViewMarkerProps["scrollEdgeEffects"]
>(stackScreenOptions.scrollEdgeEffects);

/** Apply the Stack edge policy when an iOS scroller mounts after the screen attaches. */
export function NavigationScrollMarker({
  children,
  horizontal,
}: Readonly<{ children: ReactElement; horizontal?: boolean }>) {
  const edge = useContext(NavigationEdgeContext);
  if (!supportsScrollEdge) {
    return children;
  }
  return (
    <ScrollViewMarker
      style={styles.fill}
      scrollEdgeEffects={
        horizontal ? stackScreenOptions.scrollEdgeEffects : edge
      }
    >
      {children}
    </ScrollViewMarker>
  );
}

/** Ordinary pages render their scroll content below an independently measured, pinned header. */
export function PageViewport({
  header,
  children,
  headerMinHeight = tokens.layout.header,
}: Readonly<{
  header: ReactNode;
  children: ReactNode;
  headerMinHeight?: number;
}>) {
  const { colors } = useTheme();
  const top = useContext(NavigationSafeAreaContext);
  const scrollOffset = useSharedValue(0);
  const [height, setHeight] = useState(headerMinHeight);
  const contentInset = top + height;
  return (
    <View style={styles.fill}>
      <PageScrollContext value={{ offset: scrollOffset, contentInset }}>
        {children}
        <View
          style={[
            styles.header,
            {
              backgroundColor: colors.canvas,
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
