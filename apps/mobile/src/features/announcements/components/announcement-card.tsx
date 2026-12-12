import { Image, type ImageProps } from "expo-image";
import { ArrowUpRight, X } from "lucide-react-native";
import { useEffectEvent, useLayoutEffect, useRef, useState } from "react";
import {
  ScrollView,
  StyleSheet,
  Text,
  View,
  useWindowDimensions,
  type NativeScrollEvent,
  type NativeSyntheticEvent,
  type ScrollViewInstance,
} from "react-native";
import Animated, {
  interpolateColor,
  useAnimatedScrollHandler,
  useAnimatedStyle,
  useSharedValue,
  type SharedValue,
} from "react-native-reanimated";
import { useSafeAreaInsets } from "react-native-safe-area-context";
import { Button } from "@/shared/components/button";
import { IconButton } from "@/shared/components/icon-button";
import { ImageFallback } from "@/shared/components/image-fallback";
import { useNativeImageLifecycle } from "@/shared/images/use-native-image-lifecycle";
import { solidForeground } from "@/shared/theme/solid-foreground";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

interface AnnouncementCopy {
  title?: string;
  secondaryText?: string;
}

export interface AnnouncementCardPage {
  uri: string;
  width: number;
  height: number;
  altText: string;
  copy?: AnnouncementCopy;
}

export interface AnnouncementCardProps {
  pages: readonly AnnouncementCardPage[];
  textMode: "shared" | "per-image";
  sharedCopy?: AnnouncementCopy;
  palette?: { footerColor?: string; actionColor?: string };
  actionLabel?: string;
  actionExternal?: boolean;
  /** A preview can keep prepared local artwork out of the image cache. */
  cachePolicy?: ImageProps["cachePolicy"];
  onClose: () => void;
  onAction?: () => void;
}

const maxCardWidth = 480;
const closeInset = tokens.spacing.sm;
const minMediaHeight = tokens.touch.minimum + 2 * closeInset;

/** Presents current or draft artwork without owning modal display or action routing. */
export function AnnouncementCard({
  pages,
  textMode,
  sharedCopy,
  palette,
  actionLabel,
  actionExternal,
  cachePolicy = "memory",
  onClose,
  onAction,
}: Readonly<AnnouncementCardProps>) {
  const { colors, reducedMotion } = useTheme();
  const window = useWindowDimensions();
  const insets = useSafeAreaInsets();
  const requestedWidth = Math.max(
    1,
    Math.min(
      maxCardWidth,
      window.width - 2 * tokens.spacing.screen - tokens.spacing.optical,
    ),
  );
  const maxHeight = Math.max(
    minMediaHeight,
    window.height - insets.top - insets.bottom - 2 * tokens.spacing["2xl"],
  );
  const [measuredWidth, setMeasuredWidth] = useState<number>();
  const frameWidth = Math.min(requestedWidth, measuredWidth ?? requestedWidth);
  const pager = useRef<ScrollViewInstance>(null);
  const [index, setIndex] = useState(0);
  const last = Math.max(0, pages.length - 1);
  const selected = Math.min(index, last);
  const swipeProgress = useSharedValue(0);
  const onSwipe = useAnimatedScrollHandler(({ contentOffset }) => {
    swipeProgress.set(contentOffset.x / frameWidth);
  });

  const alignPager = useEffectEvent(() => {
    swipeProgress.set(selected);
    pager.current?.scrollTo({ x: selected * frameWidth, animated: false });
  });

  useLayoutEffect(() => {
    alignPager();
  }, [frameWidth, last]);

  const first = pages[0];
  const page = pages[selected];
  if (!first || !page) {
    return null;
  }

  const mediaHeight = Math.min(
    maxHeight,
    Math.max(
      minMediaHeight,
      Math.round((frameWidth * first.height) / first.width),
    ),
  );
  const carousel = pages.length > 1;
  const copy = textMode === "shared" ? sharedCopy : page.copy;
  const footerColor = palette?.footerColor ?? colors.surface;
  const footerInk = palette?.footerColor
    ? solidForeground(footerColor)
    : colors.text;
  const secondaryInk = palette?.footerColor ? footerInk : colors.secondaryText;

  function select(next: number) {
    const target = Math.min(last, Math.max(0, next));
    swipeProgress.set(target);
    setIndex(target);
  }

  function settle(event: NativeSyntheticEvent<NativeScrollEvent>) {
    select(Math.round(event.nativeEvent.contentOffset.x / frameWidth));
  }

  function finishDrag(event: NativeSyntheticEvent<NativeScrollEvent>) {
    const { contentOffset, targetContentOffset, velocity } = event.nativeEvent;
    if (
      targetContentOffset
        ? Math.abs(targetContentOffset.x - contentOffset.x) <= 1
        : !velocity?.x
    ) {
      settle(event);
    }
  }

  const actionColor = palette?.actionColor;
  const action = actionLabel && (
    <Button
      label={actionLabel}
      onPress={onAction}
      fullWidth
      contextColor={actionColor}
      contextGradient={actionColor ? [actionColor, actionColor] : undefined}
      accessibilityRole="link"
      trailingIcon={actionExternal ? ArrowUpRight : undefined}
    />
  );

  return (
    <View
      testID="announcement-card"
      style={[
        styles.panel,
        {
          width: requestedWidth,
          maxHeight,
          backgroundColor: footerColor,
          boxShadow: colors.cardShadow,
        },
      ]}
      onLayout={({ nativeEvent: { layout } }) => {
        if (layout.width > 0) {
          setMeasuredWidth(layout.width);
        }
      }}
    >
      <View
        style={[
          styles.close,
          { backgroundColor: colors.announcement.close.surface },
        ]}
      >
        <IconButton label="Fermer" onPress={onClose}>
          <X
            accessible={false}
            size={tokens.size.icon.lg}
            color={colors.announcement.close.ink}
          />
        </IconButton>
      </View>
      <ScrollView
        style={styles.body}
        bounces={false}
        showsVerticalScrollIndicator={false}
        keyboardShouldPersistTaps="handled"
      >
        <View
          testID="announcement-media-frame"
          style={{
            height: mediaHeight,
            backgroundColor: colors.mediaPlaceholder,
          }}
          accessible
          accessibilityRole={carousel ? "adjustable" : "image"}
          accessibilityLabel={page.altText || "Illustration de l’annonce"}
          accessibilityValue={
            carousel
              ? { text: `Image ${selected + 1} sur ${pages.length}` }
              : undefined
          }
          accessibilityActions={
            carousel
              ? [
                  ...(selected > 0
                    ? [{ name: "decrement", label: "Image précédente" }]
                    : []),
                  ...(selected < last
                    ? [{ name: "increment", label: "Image suivante" }]
                    : []),
                ]
              : undefined
          }
          onAccessibilityAction={({ nativeEvent: { actionName } }) => {
            if (actionName === "increment" || actionName === "decrement") {
              const offset = actionName === "increment" ? 1 : -1;
              const target = Math.min(last, Math.max(0, selected + offset));
              pager.current?.scrollTo({
                x: target * frameWidth,
                animated: false,
              });
              select(target);
            }
          }}
        >
          {carousel ? (
            <Animated.ScrollView
              ref={pager}
              testID="announcement-pager"
              horizontal
              pagingEnabled
              bounces={false}
              directionalLockEnabled
              removeClippedSubviews={false}
              showsHorizontalScrollIndicator={false}
              automaticallyAdjustContentInsets={false}
              contentInsetAdjustmentBehavior="never"
              accessibilityElementsHidden
              importantForAccessibility="no-hide-descendants"
              onScroll={reducedMotion ? undefined : onSwipe}
              scrollEventThrottle={16}
              onScrollEndDrag={finishDrag}
              onMomentumScrollEnd={settle}
            >
              {pages.map((item, position) => (
                <Artwork
                  key={`${position}:${item.uri}`}
                  page={item}
                  cachePolicy={cachePolicy}
                  width={frameWidth}
                  height={mediaHeight}
                />
              ))}
            </Animated.ScrollView>
          ) : (
            <Artwork
              page={page}
              cachePolicy={cachePolicy}
              width={frameWidth}
              height={mediaHeight}
            />
          )}
          {carousel && (
            <View
              testID="announcement-page-indicator"
              pointerEvents="none"
              accessible={false}
              importantForAccessibility="no-hide-descendants"
              style={[
                styles.indicator,
                { backgroundColor: colors.announcement.indicator.surface },
              ]}
            >
              {pages.map((item, position) => (
                <IndicatorDot
                  key={`${position}:${item.uri}`}
                  position={position}
                  selected={selected === position}
                  progress={swipeProgress}
                  paint={colors.announcement.indicator}
                  reducedMotion={reducedMotion}
                />
              ))}
            </View>
          )}
        </View>

        {(copy?.title || copy?.secondaryText || actionLabel) && (
          <View style={styles.footer} testID="announcement-footer">
            {(copy?.title || copy?.secondaryText) && (
              <View style={styles.copy}>
                {copy?.title && (
                  <Text
                    accessibilityRole="header"
                    style={[tokens.typography.headingLg, { color: footerInk }]}
                  >
                    {copy.title}
                  </Text>
                )}
                {copy?.secondaryText && (
                  <Text
                    style={[tokens.typography.body, { color: secondaryInk }]}
                  >
                    {copy.secondaryText}
                  </Text>
                )}
              </View>
            )}
            {action &&
              (onAction ? (
                action
              ) : (
                <View
                  accessible
                  accessibilityRole="text"
                  accessibilityLabel={actionLabel}
                  pointerEvents="none"
                >
                  <View
                    accessibilityElementsHidden
                    importantForAccessibility="no-hide-descendants"
                  >
                    {action}
                  </View>
                </View>
              ))}
          </View>
        )}
      </ScrollView>
    </View>
  );
}

function IndicatorDot({
  position,
  selected,
  progress,
  paint,
  reducedMotion,
}: Readonly<{
  position: number;
  selected: boolean;
  progress: SharedValue<number>;
  paint: { active: string; inactive: string };
  reducedMotion: boolean;
}>) {
  const emphasis = useAnimatedStyle(() => {
    if (reducedMotion) {
      return { backgroundColor: selected ? paint.active : paint.inactive };
    }
    const selection = 1 - Math.min(1, Math.abs(progress.get() - position));
    return {
      backgroundColor: interpolateColor(
        selection,
        [0, 1],
        [paint.inactive, paint.active],
      ),
    };
  });
  return <Animated.View style={[styles.dot, emphasis]} />;
}

function Artwork({
  page,
  cachePolicy,
  width,
  height,
}: Readonly<{
  page: AnnouncementCardPage;
  cachePolicy: ImageProps["cachePolicy"];
  width: number;
  height: number;
}>) {
  const image = useNativeImageLifecycle(page.uri);
  return (
    <View style={[styles.artwork, { width, height }]}>
      {page.uri && image.status !== "failed" ? (
        <Image
          key={image.attemptKey}
          accessible={false}
          source={{ uri: page.uri }}
          contentFit="contain"
          cachePolicy={cachePolicy}
          style={StyleSheet.absoluteFill}
          onDisplay={image.onDisplay}
          onError={image.onError}
        />
      ) : (
        <ImageFallback />
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  panel: {
    alignSelf: "center",
    maxWidth: "100%",
    borderRadius: tokens.radius.panel,
    overflow: "hidden",
  },
  close: {
    position: "absolute",
    top: closeInset,
    right: closeInset,
    zIndex: 1,
    borderRadius: tokens.radius.full,
  },
  body: { flexGrow: 0, flexShrink: 1 },
  artwork: { alignItems: "center", justifyContent: "center" },
  indicator: {
    position: "absolute",
    bottom: tokens.spacing.sm,
    alignSelf: "center",
    minHeight: tokens.spacing.xl,
    borderRadius: tokens.radius.full,
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
    paddingHorizontal: tokens.spacing.sm,
  },
  dot: {
    width: tokens.spacing.tight,
    height: tokens.spacing.tight,
    borderRadius: tokens.radius.full,
  },
  footer: {
    paddingTop: tokens.layout.surface.inset,
    paddingHorizontal: tokens.layout.surface.inset,
    paddingBottom: tokens.spacing.md,
    gap: tokens.spacing.sm,
  },
  copy: { gap: tokens.spacing.xs },
});
