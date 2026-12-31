import { Stack } from "expo-router";
import { useHeaderHeight } from "expo-router/react-navigation";
import { useEffect, useState, type PropsWithChildren } from "react";
import {
  AccessibilityInfo,
  StyleSheet,
  Text,
  useWindowDimensions,
  View,
} from "react-native";
import { stackScreenOptions } from "@/shared/native/stack-screen-options";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import {
  NavigationEdgeContext,
  supportsScrollEdge,
} from "./navigation-backdrop";
import { Page } from "./page";
import { BackButton } from "./page-header";
import { PageScrollContext } from "./page-scroll-binding";

const softEdge = { top: "soft" } as const;

function useScrollEdge() {
  const [opaque, setOpaque] = useState(true);
  useEffect(() => {
    if (!supportsScrollEdge) {
      return;
    }
    let pending = true;
    const subscription = AccessibilityInfo.addEventListener(
      "reduceTransparencyChanged",
      (enabled) => {
        pending = false;
        setOpaque(enabled);
      },
    );
    void AccessibilityInfo.isReduceTransparencyEnabled().then(
      (enabled) => {
        if (pending) {
          setOpaque(enabled);
        }
      },
      () => {
        // Keep a solid background until iOS reports the preference.
      },
    );
    return () => {
      pending = false;
      subscription.remove();
    };
  }, []);
  return opaque ? stackScreenOptions.scrollEdgeEffects : softEdge;
}

/** Fixed controls stay opaque. UIKit alone can soften the content of each mounted vertical list. */
export function FixedNavigation({ children }: PropsWithChildren) {
  const scrollEdgeEffects = useScrollEdge();
  if (!supportsScrollEdge) {
    return children;
  }
  return (
    <NavigationEdgeContext value={scrollEdgeEffects}>
      <Stack.Screen options={{ scrollEdgeEffects }} />
      {children}
    </NavigationEdgeContext>
  );
}

/** The native bar owns the top safe area across list and feedback replacements. */
export function NativeStackPage({
  title,
  children,
}: PropsWithChildren<{ title: string }>) {
  const { colors } = useTheme();
  const { width } = useWindowDimensions();
  const headerHeight = useHeaderHeight();
  const scrollEdgeEffects = useScrollEdge();
  const soft = scrollEdgeEffects.top === "soft";
  const leading = (
    <View style={styles.leading}>
      <BackButton />
      <Text
        accessibilityRole="header"
        accessibilityLabel={title}
        numberOfLines={1}
        adjustsFontSizeToFit
        maxFontSizeMultiplier={
          tokens.size.control.compact / tokens.typography.navigation.lineHeight
        }
        style={[
          tokens.typography.navigation,
          {
            color: colors.text,
            maxWidth: width - 2 * tokens.size.control.default,
          },
        ]}
      >
        {title}
      </Text>
    </View>
  );

  return (
    <Page edges={["left", "right", "bottom"]}>
      <Stack.Screen
        options={{
          headerShown: true,
          headerTransparent: true,
          headerStyle: {
            backgroundColor: soft ? "transparent" : colors.canvas,
          },
          headerShadowVisible: false,
          headerBackVisible: false,
          headerTitle: "",
          headerLeft: supportsScrollEdge ? undefined : () => leading,
          scrollEdgeEffects,
        }}
      />
      {supportsScrollEdge && (
        <Stack.Toolbar placement="left">
          <Stack.Toolbar.View hidesSharedBackground>
            {leading}
          </Stack.Toolbar.View>
        </Stack.Toolbar>
      )}
      <NavigationEdgeContext value={scrollEdgeEffects}>
        <PageScrollContext
          value={{
            // UIKit softens the first line below the bar. Keep its clearance stable when transparency changes.
            contentInset:
              headerHeight + (supportsScrollEdge ? tokens.spacing.lg : 0),
          }}
        >
          {children}
        </PageScrollContext>
      </NavigationEdgeContext>
    </Page>
  );
}

const styles = StyleSheet.create({
  leading: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.md,
  },
});
