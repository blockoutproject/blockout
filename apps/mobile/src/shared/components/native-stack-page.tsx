import { Stack, useRoute, useRouter } from "expo-router";
import {
  useHeaderHeight,
  useNavigationState,
} from "expo-router/react-navigation";
import { useEffect, useState, type PropsWithChildren } from "react";
import {
  AccessibilityInfo,
  Image,
  Platform,
  Pressable,
  StyleSheet,
  Text,
  useWindowDimensions,
  View,
} from "react-native";
import { backOrHome } from "@/shared/native/home-href";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { supportsScrollEdge } from "./navigation-backdrop";
import { Page } from "./page";
import { PageScrollContext } from "./page-scroll-binding";

const backIcons = {
  light: require("../../../assets/navigation/back.png"),
  dark: require("../../../assets/navigation/back-dark.png"),
};
const softEdge = { top: "soft" } as const;

function HeaderFade() {
  const { colors } = useTheme();
  const [opaque, setOpaque] = useState(Platform.OS === "ios");
  useEffect(() => {
    if (Platform.OS !== "ios") {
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
  return (
    <View
      pointerEvents="none"
      style={[
        StyleSheet.absoluteFill,
        opaque
          ? { backgroundColor: colors.canvas }
          : {
              backgroundImage: `linear-gradient(to bottom, ${colors.canvas}, ${colors.canvas}f5 67%, ${colors.canvas}d9 77%, ${colors.canvas}00)`,
            },
      ]}
    />
  );
}

function AndroidBack({ onPress }: Readonly<{ onPress: () => void }>) {
  const { scheme } = useTheme();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel="Retour"
      onPress={onPress}
      android_ripple={{
        borderless: true,
        foreground: true,
        radius: tokens.size.control.default / 2,
      }}
      style={styles.back}
    >
      <Image accessible={false} source={backIcons[scheme]} />
    </Pressable>
  );
}

/** A transparent native bar owns the top safe area, including when the page changes scrollers. */
export function NativeStackPage({
  title,
  indexBackTitle,
  children,
}: PropsWithChildren<{
  title: string;
  indexBackTitle: string;
}>) {
  const { colors } = useTheme();
  const router = useRouter();
  const { key } = useRoute();
  const { width } = useWindowDimensions();
  const contentInset = useHeaderHeight();
  // UIKit supplies a Back button only for a predecessor in this stack.
  const previous = useNavigationState(
    ({ routes }) =>
      routes[routes.findIndex((route) => route.key === key) - 1]?.name,
  );
  const localBack = previous !== undefined;
  const leave = () => backOrHome(router);
  // UIKit moves oversized toolbar items into the overflow menu before fitting the text.
  const heading = (
    <Text
      accessibilityRole="header"
      accessibilityLabel={title}
      numberOfLines={1}
      adjustsFontSizeToFit
      maxFontSizeMultiplier={Platform.OS === "ios" ? 1.5 : undefined}
      style={[
        styles.title,
        {
          color: colors.text,
          maxWidth: width - 2 * tokens.size.control.default,
        },
      ]}
    >
      {title}
    </Text>
  );

  return (
    <Page edges={["left", "right", "bottom"]}>
      <Stack.Screen
        options={{
          headerShown: true,
          headerTransparent: true,
          headerShadowVisible: false,
          headerTintColor: colors.icon,
          headerBackground: supportsScrollEdge
            ? undefined
            : () => <HeaderFade />,
          scrollEdgeEffects: softEdge,
          ...(Platform.OS === "ios"
            ? {
                headerBackVisible: localBack,
                headerTitle: "",
                headerBackButtonDisplayMode: "minimal",
                headerBackTitle:
                  previous === "index" ? indexBackTitle : undefined,
              }
            : {
                // The automatic arrow uses a different inset from a leading action.
                headerBackVisible: false,
                headerLeft: () => <AndroidBack onPress={leave} />,
                headerTitle: () => heading,
              }),
        }}
      />
      {Platform.OS === "ios" && (
        <Stack.Toolbar placement="left">
          {!localBack && (
            <Stack.Toolbar.Button
              icon="chevron.backward"
              accessibilityLabel="Retour"
              onPress={leave}
            />
          )}
          <Stack.Toolbar.View hidesSharedBackground>
            {heading}
          </Stack.Toolbar.View>
        </Stack.Toolbar>
      )}
      {/* The soft edge extends below the bar. Keep the first line clear at rest. */}
      <PageScrollContext
        value={{
          contentInset:
            contentInset + (supportsScrollEdge ? tokens.spacing.lg : 0),
          scrollEdgeEffects: softEdge,
        }}
      >
        {children}
      </PageScrollContext>
    </Page>
  );
}

const styles = StyleSheet.create({
  title: {
    fontSize: Platform.OS === "android" ? 22 : 20,
    fontWeight: Platform.OS === "android" ? "500" : "600",
    maxHeight: tokens.size.control.compact,
  },
  back: {
    marginEnd: tokens.spacing.sm,
    width: tokens.size.control.default,
    height: tokens.size.control.default,
    alignItems: "center",
    justifyContent: "center",
  },
});
