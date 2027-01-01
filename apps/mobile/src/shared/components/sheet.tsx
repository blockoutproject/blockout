import { hiddenScrollIndicators } from "@/shared/native/scroll-indicators";
import { useNativeSplashLayout } from "@/shared/native/native-splash-handoff";
import { X } from "lucide-react-native";
import type { PropsWithChildren } from "react";
import {
  Platform,
  ScrollView,
  StyleSheet,
  Text,
  View,
  type ScrollViewProps,
} from "react-native";
import {
  SafeAreaView,
  useSafeAreaFrame,
  useSafeAreaInsets,
} from "react-native-safe-area-context";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { IconButton } from "./icon-button";
import { BackButton } from "./page-header";

// UIKit can scale the entire sheet down, including the hit area of its controls.
const sheetActionSize = tokens.size.control.default;

/** Register these options in the owning Expo Router layout before opening a sheet route. */
export const sheetScreenOptions = {
  presentation: "formSheet",
  animation: "default",
  headerShown: false,
  sheetGrabberVisible: true,
  sheetAllowedDetents: "fitToContents",
  // On Android, content can settle while the resize animation still holds the first height.
  sheetResizeAnimationEnabled: false,
} as const;

/** Native contextual sheets use the same surface during presentation and inside their content. */
export function useSheetScreenOptions() {
  const { colors, reducedMotion } = useTheme();
  return {
    ...sheetScreenOptions,
    animation: reducedMotion ? "none" : sheetScreenOptions.animation,
    contentStyle: { backgroundColor: colors.surface },
  } as const;
}

interface SheetViewportProps extends PropsWithChildren {
  /** Supply only when the scrollable sheet displays remote data; static choices have no refresh gesture. */
  refreshControl?: ScrollViewProps["refreshControl"];
  /** The sheet's single native scroller can advance its current option list. */
  onScroll?: ScrollViewProps["onScroll"];
}

/** Intrinsic contextual content; callers compose SheetContent and retain their own close, refresh and command state. */
export interface SheetProps extends SheetViewportProps {
  onClose: () => void;
  /** A nested choice returns to the previous sheet instead of dismissing the whole panel. */
  back?: boolean;
  /** Disables the close action while the caller's confirmed command is in progress. */
  closeDisabled?: boolean;
  title: string;
  message?: string;
}

export function Sheet({
  onClose,
  back = false,
  closeDisabled = false,
  title,
  message,
  refreshControl,
  onScroll,
  children,
}: Readonly<SheetProps>) {
  const { colors } = useTheme();
  return (
    <SheetViewport refreshControl={refreshControl} onScroll={onScroll}>
      <View style={styles.introduction}>
        <View style={styles.titleRow}>
          {back && (
            <BackButton onPress={onClose} targetSize={sheetActionSize} />
          )}
          <Text
            accessibilityRole="header"
            accessibilityLabel={title}
            style={[styles.title, { color: colors.text }]}
          >
            {title}
          </Text>
          {!back && (
            <SheetCloseButton onClose={onClose} disabled={closeDisabled} />
          )}
        </View>
        {message && (
          <Text style={[styles.message, { color: colors.secondaryText }]}>
            {message}
          </Text>
        )}
      </View>
      {children}
    </SheetViewport>
  );
}

export function SheetCloseButton({
  onClose,
  disabled,
}: Readonly<{ onClose(): void; disabled?: boolean }>) {
  const { colors } = useTheme();
  return (
    <IconButton
      surface="header"
      label="Fermer"
      targetSize={sheetActionSize}
      onPress={onClose}
      disabled={disabled}
    >
      <X accessible={false} size={tokens.size.icon.lg} color={colors.icon} />
    </IconButton>
  );
}

/** Keeps intrinsic content inside one bounded native scroll view; the presenter owns detents and dismissal. */
export function SheetViewport({
  backgroundColor,
  refreshControl,
  onScroll,
  children,
}: Readonly<SheetViewportProps & { backgroundColor?: string }>) {
  const { colors } = useTheme();
  const onLayout = useNativeSplashLayout();
  const frame = useSafeAreaFrame();
  const insets = useSafeAreaInsets();

  return (
    <ScrollView
      {...hiddenScrollIndicators}
      onLayout={onLayout}
      style={[
        styles.screen,
        { backgroundColor: backgroundColor ?? colors.surface },
        // Screens' Android presenter excludes the top system inset; bound the scroll viewport to the same space.
        Platform.OS === "android" && {
          maxHeight: frame.height - insets.top,
        },
      ]}
      alwaysBounceVertical={!!refreshControl}
      refreshControl={refreshControl}
      onScroll={onScroll}
      nestedScrollEnabled
      keyboardShouldPersistTaps="handled"
      automaticallyAdjustKeyboardInsets
      contentInsetAdjustmentBehavior="automatic"
    >
      {Platform.OS === "ios" ? (
        children
      ) : (
        <SafeAreaView edges={["bottom"]}>{children}</SafeAreaView>
      )}
    </ScrollView>
  );
}

/** Insets contextual content once; bounded lists group their rows inside this body without owning sheet geometry. */
export function SheetContent({
  children,
  compact,
}: Readonly<PropsWithChildren<{ compact?: boolean }>>) {
  return (
    <View style={[styles.sheetContent, compact && styles.compact]}>
      {children}
    </View>
  );
}

const styles = StyleSheet.create({
  screen: { flexGrow: 0, flexShrink: 1 },
  sheetContent: {
    paddingTop: tokens.layout.section.gap,
    paddingHorizontal: tokens.spacing.lg,
    paddingBottom: tokens.spacing.lg,
    gap: tokens.layout.section.gap,
  },
  compact: { paddingTop: tokens.spacing.xs },
  // The native grabber owns its own handle; the title keeps the approved 24+8-point content clearance.
  introduction: {
    paddingTop: tokens.spacing["2xl"] + tokens.spacing.sm,
    paddingHorizontal: tokens.spacing.lg,
    gap: tokens.spacing.xs,
  },
  titleRow: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.md,
  },
  title: { ...tokens.typography.heading, flex: 1 },
  message: tokens.typography.body,
});
