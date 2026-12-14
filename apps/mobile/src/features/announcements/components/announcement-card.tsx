import { Image } from "expo-image";
import {
  ArrowUpRight,
  ChevronLeft,
  ChevronRight,
  X,
} from "lucide-react-native";
import { useRef, useState } from "react";
import {
  Modal,
  Pressable,
  StyleSheet,
  Text,
  useWindowDimensions,
  View,
  type StyleProp,
  type ViewStyle,
} from "react-native";
import {
  GestureDetector,
  GestureHandlerRootView,
  ScrollView,
} from "react-native-gesture-handler";
import Animated from "react-native-reanimated";
import { SafeAreaProvider, SafeAreaView } from "react-native-safe-area-context";
import type {
  AnnouncementImageResponse,
  AnnouncementMessageResponse,
} from "../../../../.generated/schemas/index.zod";
import { Button } from "@/shared/components/button";
import { ActionFeedbackProvider } from "@/shared/components/action-feedback";
import { IconButton } from "@/shared/components/icon-button";
import { ImageFallback } from "@/shared/components/image-fallback";
import { LoadingGroup } from "@/shared/components/loading-group";
import { Skeleton } from "@/shared/components/skeleton";
import { Surface } from "@/shared/components/surface";
import { useNativeImageLifecycle } from "@/shared/images/use-native-image-lifecycle";
import { safeWebsite } from "@/shared/native/safe-website";
import { useNativeHandoff } from "@/shared/native/use-native-handoff";
import { hiddenScrollIndicators } from "@/shared/native/scroll-indicators";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { useOperatorImage } from "../api/administration";
import { useAnnouncementImage } from "../api/reader";
import { useAnnouncementSwipe } from "./use-announcement-swipe";

interface MediaProps {
  image: AnnouncementImageResponse;
  style: StyleProp<ViewStyle>;
}

export function AnnouncementMedia({ image, style }: Readonly<MediaProps>) {
  const uri = useOperatorImage(image);
  return <Media uri={uri} style={style} />;
}

function ReaderMedia({
  id,
  image,
  style,
}: Readonly<MediaProps & { id: string }>) {
  const uri = useAnnouncementImage(id, image);
  return <Media uri={uri} style={style} />;
}

/** Preserve the frame through download and native decode failures. */
function Media({
  uri,
  style,
}: Readonly<{
  uri: string | null | undefined;
  style: StyleProp<ViewStyle>;
}>) {
  const { colors } = useTheme();
  const nativeImage = useNativeImageLifecycle(uri ?? undefined);
  return (
    <View
      style={[
        styles.media,
        { backgroundColor: colors.mediaPlaceholder },
        style,
      ]}
    >
      {uri === null ? (
        <LoadingGroup
          label="Chargement de l’image"
          style={StyleSheet.absoluteFill}
        >
          <Skeleton
            height="100%"
            shape="rectangle"
            radius={tokens.media.radius.profile}
          />
        </LoadingGroup>
      ) : uri && nativeImage.status !== "failed" ? (
        <Image
          key={nativeImage.attemptKey}
          source={{ uri }}
          cachePolicy="none"
          contentFit="contain"
          accessible
          accessibilityRole="image"
          accessibilityLabel="Image de l’annonce"
          style={StyleSheet.absoluteFill}
          onDisplay={nativeImage.onDisplay}
          onError={nativeImage.onError}
        />
      ) : (
        <ImageFallback label="Image indisponible" />
      )}
    </View>
  );
}

interface AnnouncementCardProps {
  message: AnnouncementMessageResponse;
  period?: string;
  editor?: boolean;
  reader?: {
    id: string;
    visible: boolean;
    onShow(): void;
    onDismiss(): void;
    onLink(): void;
  };
  onClose(): void;
}

/** Preview and public reading share the same slide, attribution and frame. */
export function AnnouncementCard({
  message,
  period,
  editor,
  reader,
  onClose,
}: Readonly<AnnouncementCardProps>) {
  const { colors, reducedMotion } = useTheme();
  const { fontScale, height } = useWindowDimensions();
  const maxBylineHeight = Math.min(
    tokens.typography.body.lineHeight * fontScale * 4,
    height / 3,
  );
  const [index, setIndex] = useState(0);
  const { images } = message;
  const swipe = useAnnouncementSwipe(images.length > 1, reducedMotion, onClose);
  if (index > 0 && !images[index]) {
    setIndex(0);
  }
  const copy =
    message.wordingMode === "per-image" && images[index]
      ? images[index]
      : message;
  const title = copy.title?.trim();
  const text = copy.text?.trim();
  const sponsor = message.sponsorName?.trim();
  const url = message.url?.trim();
  const secondary = [tokens.typography.body, { color: colors.secondaryText }];

  function showImage(next: number) {
    if (next !== index && images[next]) {
      setIndex(next);
      swipe.story.ref.current?.scrollTo({ y: 0, animated: false });
    }
  }

  return (
    <Modal
      testID="announcement-modal"
      visible={reader?.visible ?? true}
      onShow={reader?.onShow}
      onDismiss={reader?.onDismiss}
      transparent
      animationType={reducedMotion ? "none" : "fade"}
      onRequestClose={onClose}
    >
      <GestureHandlerRootView>
        <SafeAreaProvider>
          <Animated.View
            pointerEvents="none"
            style={[
              StyleSheet.absoluteFill,
              { backgroundColor: colors.overlayScrim },
              swipe.scrim,
            ]}
          />
          <ActionFeedbackProvider scopeKey={reader?.id ?? "preview"}>
            <Pressable
              testID="announcement-backdrop"
              accessible={false}
              style={StyleSheet.absoluteFill}
              onPress={onClose}
            />
            <SafeAreaView pointerEvents="box-none" style={styles.center}>
              <GestureDetector gesture={swipe.gesture}>
                <Animated.View
                  testID="announcement-card"
                  onLayout={swipe.onLayout}
                  style={[styles.story, swipe.style]}
                >
                  <Surface
                    raised
                    accessibilityViewIsModal
                    onAccessibilityEscape={onClose}
                    style={styles.card}
                  >
                    <View style={styles.toolbar}>
                      <ScrollView
                        {...hiddenScrollIndicators}
                        {...swipe.byline}
                        style={{ flex: 1, maxHeight: maxBylineHeight }}
                        alwaysBounceVertical={false}
                      >
                        <Text style={secondary}>
                          {sponsor ? "Sponsorisé par " : "Annonce "}
                          <Text
                            style={[
                              tokens.typography.strong,
                              { color: colors.text },
                            ]}
                          >
                            {sponsor || "Blockout"}
                          </Text>
                        </Text>
                      </ScrollView>
                      <IconButton label="Fermer l’annonce" onPress={onClose}>
                        <View
                          style={[
                            styles.close,
                            { backgroundColor: colors.subtle },
                          ]}
                        >
                          <X
                            accessible={false}
                            color={colors.icon}
                            size={tokens.size.icon.md}
                          />
                        </View>
                      </IconButton>
                    </View>
                    <ScrollView
                      {...hiddenScrollIndicators}
                      style={styles.story}
                      {...swipe.story}
                      alwaysBounceVertical={false}
                    >
                      {images.length > 0 && (
                        <Carousel
                          scroll={swipe.pager}
                          id={reader?.id}
                          images={images}
                          index={index}
                          onSelect={showImage}
                        />
                      )}
                      <View
                        style={[
                          styles.inset,
                          images.length > 1 && {
                            paddingTop: tokens.spacing.tight,
                          },
                        ]}
                      >
                        {(!!title || !!text) && (
                          <View
                            accessibilityLiveRegion="polite"
                            style={styles.copy}
                          >
                            {!!title && (
                              <Text
                                accessibilityRole="header"
                                style={[
                                  tokens.typography.heading,
                                  { color: colors.text },
                                ]}
                              >
                                {title}
                              </Text>
                            )}
                            {!!text && (
                              <Text
                                style={[styles.body, { color: colors.text }]}
                              >
                                {text}
                              </Text>
                            )}
                          </View>
                        )}
                        {reader ? (
                          <ReaderAction
                            message={message}
                            onLink={reader.onLink}
                            onClose={onClose}
                          />
                        ) : (
                          <AnnouncementAction message={message} />
                        )}
                        {!reader && (
                          <View
                            style={[
                              styles.details,
                              { backgroundColor: colors.subtle },
                            ]}
                          >
                            <Text
                              style={[
                                tokens.typography.strong,
                                { color: colors.text },
                              ]}
                            >
                              Tout le monde
                            </Text>
                            <Text style={secondary}>{period}</Text>
                            {!!url && <Text style={secondary}>{url}</Text>}
                          </View>
                        )}
                        {editor && (
                          <Button
                            fullWidth
                            variant="secondary"
                            label="Retour à l’éditeur"
                            onPress={onClose}
                          />
                        )}
                      </View>
                    </ScrollView>
                  </Surface>
                </Animated.View>
              </GestureDetector>
            </SafeAreaView>
          </ActionFeedbackProvider>
        </SafeAreaProvider>
      </GestureHandlerRootView>
    </Modal>
  );
}

/** Keep handoff feedback inside the reader and count only explicit link attempts. */
function ReaderAction({
  message,
  onLink,
  onClose,
}: Readonly<{
  message: AnnouncementMessageResponse;
  onLink(): void;
  onClose(): void;
}>) {
  const destination = safeWebsite(message.url?.trim());
  const { open, pending } = useNativeHandoff(destination, undefined, onLink);
  return destination ? (
    <AnnouncementAction
      message={message}
      onPress={() => void open()}
      loading={pending}
    />
  ) : (
    <AnnouncementAction message={message} onPress={onClose} />
  );
}

function AnnouncementAction({
  message,
  onPress,
  loading,
}: Readonly<{
  message: AnnouncementMessageResponse;
  onPress?: () => void;
  loading?: boolean;
}>) {
  const destination = safeWebsite(message.url?.trim());
  return (
    <Button
      fullWidth
      label={
        message.actionLabel?.trim() ||
        (destination ? "En savoir plus" : "Compris")
      }
      trailingIcon={destination ? ArrowUpRight : undefined}
      disabled={!onPress}
      loading={loading}
      onPress={onPress}
    />
  );
}

/** All pages occupy the first image's frame, including a failed first image. */
function Carousel({
  scroll,
  id,
  images,
  index,
  onSelect,
}: Readonly<{
  scroll: ReturnType<typeof useAnnouncementSwipe>["pager"];
  id?: string;
  images: AnnouncementImageResponse[];
  index: number;
  onSelect(index: number): void;
}>) {
  const { colors, reducedMotion } = useTheme();
  const pager = scroll.ref;
  const movingByArrow = useRef(false);
  const { height } = useWindowDimensions();
  const [width, setWidth] = useState(0);
  const aspectRatio = images[0].width / images[0].height;
  const maxHeight = Math.max(172, height - 370);
  const pageStyle = { width, aspectRatio, borderRadius: 0 };
  const count = images.length;

  function goTo(next: number) {
    movingByArrow.current = true;
    pager.current?.scrollTo({ x: next * width, animated: !reducedMotion });
    onSelect(next);
  }

  return (
    <>
      <View style={{ backgroundColor: colors.mediaPlaceholder }}>
        <ScrollView
          {...hiddenScrollIndicators}
          {...scroll}
          horizontal
          pagingEnabled
          directionalLockEnabled
          bounces={false}
          scrollEnabled={count > 1}
          onLayout={({ nativeEvent }) => setWidth(nativeEvent.layout.width)}
          style={[
            styles.frame,
            {
              aspectRatio,
              maxHeight,
              maxWidth: maxHeight * aspectRatio,
            },
          ]}
          onContentSizeChange={() =>
            pager.current?.scrollTo({ x: index * width, animated: false })
          }
          onScrollBeginDrag={() => {
            movingByArrow.current = false;
          }}
          onMomentumScrollEnd={({ nativeEvent }) => {
            // Interrupted arrow animations can still report an earlier page.
            if (movingByArrow.current) {
              return;
            }
            const next = Math.round(
              nativeEvent.contentOffset.x / nativeEvent.layoutMeasurement.width,
            );
            onSelect(next);
          }}
        >
          {images.map((image, i) => (
            <View
              key={image.id}
              accessibilityElementsHidden={i !== index}
              importantForAccessibility={
                i === index ? "auto" : "no-hide-descendants"
              }
            >
              {id ? (
                <ReaderMedia id={id} image={image} style={pageStyle} />
              ) : (
                <AnnouncementMedia image={image} style={pageStyle} />
              )}
            </View>
          ))}
        </ScrollView>
      </View>
      {count > 1 && (
        <View style={styles.controls}>
          <IconButton
            label="Image précédente"
            disabled={index === 0}
            onPress={() => goTo(index - 1)}
          >
            <ChevronLeft
              accessible={false}
              color={colors.icon}
              size={tokens.size.icon.md}
            />
          </IconButton>
          <Text
            accessibilityLiveRegion="polite"
            accessibilityLabel={`Image ${index + 1} sur ${count}`}
            style={[tokens.typography.strong, { color: colors.text }]}
          >
            {index + 1} / {count}
          </Text>
          <IconButton
            label="Image suivante"
            disabled={index === count - 1}
            onPress={() => goTo(index + 1)}
          >
            <ChevronRight
              accessible={false}
              color={colors.icon}
              size={tokens.size.icon.md}
            />
          </IconButton>
        </View>
      )}
    </>
  );
}

const inset = tokens.spacing.lg + tokens.spacing.optical;

const styles = StyleSheet.create({
  center: { flex: 1, justifyContent: "center", padding: tokens.spacing.screen },
  card: { padding: 0, gap: 0, maxHeight: "100%", flexShrink: 1 },
  toolbar: {
    flexDirection: "row",
    alignItems: "center",
    paddingVertical: tokens.spacing.xs,
    paddingLeft: inset,
    minHeight: 54,
    paddingRight: tokens.spacing.sm,
  },
  close: {
    width: 32,
    height: 32,
    borderRadius: tokens.radius.full,
    alignItems: "center",
    justifyContent: "center",
  },
  story: { flexGrow: 0, flexShrink: 1 },
  inset: {
    padding: inset,
    gap: inset,
  },
  copy: { gap: tokens.spacing.sm },
  body: { ...tokens.typography.body, fontSize: 15, lineHeight: 22 },
  details: {
    padding: tokens.spacing.md,
    borderRadius: tokens.radius.control,
    gap: tokens.spacing.xs,
  },
  media: {
    overflow: "hidden",
    alignItems: "center",
    justifyContent: "center",
    borderRadius: tokens.media.radius.profile,
  },
  frame: { width: "100%", alignSelf: "center", flexGrow: 0 },
  controls: {
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "center",
  },
});
