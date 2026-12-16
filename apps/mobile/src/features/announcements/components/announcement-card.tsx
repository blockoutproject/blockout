import { Image } from "expo-image";
import {
  ArrowUpRight,
  ChevronLeft,
  ChevronRight,
  type LucideIcon,
  X,
} from "lucide-react-native";
import {
  createContext,
  useContext,
  useLayoutEffect,
  useRef,
  useState,
} from "react";
import {
  AppState,
  Modal,
  Platform,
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
import type { ActionProps } from "@/shared/components/action";
import { ActionFeedbackProvider } from "@/shared/components/action-feedback";
import { Button } from "@/shared/components/button";
import { IconButton } from "@/shared/components/icon-button";
import { ImageFallback } from "@/shared/components/image-fallback";
import { LoadingGroup } from "@/shared/components/loading-group";
import { LoadingIndicator } from "@/shared/components/loading-indicator";
import { Skeleton } from "@/shared/components/skeleton";
import { Surface } from "@/shared/components/surface";
import { useNativeImageLifecycle } from "@/shared/images/use-native-image-lifecycle";
import { safeWebsite } from "@/shared/native/safe-website";
import { useNativeHandoff } from "@/shared/native/use-native-handoff";
import { hiddenScrollIndicators } from "@/shared/native/scroll-indicators";
import { useTheme } from "@/shared/theme/theme-provider";
import { announcementSurface } from "@/shared/theme/finishes";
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
  const source = useAnnouncementImage(id, image);
  return <Media {...source} style={style} />;
}

/** Preserve the frame through download and native decode failures. */
function Media({
  uri,
  cacheInMemory = false,
  style,
}: Readonly<{
  uri: string | null | undefined;
  cacheInMemory?: boolean;
  style: StyleProp<ViewStyle>;
}>) {
  const { colors } = useTheme();
  const nativeImage = useNativeImageLifecycle(uri ?? undefined);
  const available = !!uri && nativeImage.status !== "failed";
  const displayed = available && nativeImage.status === "displayed";
  const pending = uri === null || (available && !displayed);
  return (
    <View
      accessible={displayed}
      accessibilityRole={displayed ? "image" : undefined}
      accessibilityLabel={displayed ? "Image de l’annonce" : undefined}
      style={[
        styles.media,
        { backgroundColor: colors.mediaPlaceholder },
        style,
      ]}
    >
      {available && (
        <Image
          key={nativeImage.attemptKey}
          source={{ uri }}
          cachePolicy={cacheInMemory ? "memory" : "none"}
          contentFit="contain"
          accessible={false}
          testID="announcement-image"
          style={StyleSheet.absoluteFill}
          onDisplay={nativeImage.onDisplay}
          onError={nativeImage.onError}
        />
      )}
      {pending ? (
        <LoadingGroup
          label="Chargement de l’image"
          style={StyleSheet.absoluteFill}
        >
          <Skeleton
            height="100%"
            shape="rectangle"
            radius={tokens.media.radius.profile}
          />
          <LoadingIndicator
            color={colors.secondaryText}
            style={StyleSheet.absoluteFill}
          />
        </LoadingGroup>
      ) : (
        !available && <ImageFallback label="Image indisponible" />
      )}
    </View>
  );
}

export function defaultActionLabel(hasLink: boolean) {
  return hasLink ? "En savoir plus" : "Compris";
}

function CarouselArrow({
  icon: Icon,
  ...action
}: Readonly<ActionProps & { icon: LucideIcon }>) {
  const { colors, scheme } = useTheme();
  return (
    <IconButton {...action}>
      <View style={[styles.control, announcementSurface[scheme].arrow]}>
        <Icon
          accessible={false}
          color={colors.icon}
          size={tokens.size.icon.md}
        />
      </View>
    </IconButton>
  );
}

interface AnnouncementCardProps {
  message: AnnouncementMessageResponse;
  reader?: {
    id: string;
    onShow(): void;
    onLink(): void;
  };
  onClose(): void;
}

export const AnnouncementPreviewVisibility = createContext<
  ((open: boolean) => void) | null
>(null);

/** A transparent preview and a public card share a single native presentation slot. */
function useCardPresentation({
  reader,
  onClose,
}: Readonly<AnnouncementCardProps>) {
  const setPreview = useContext(AnnouncementPreviewVisibility);
  const preview = !reader;
  const shown = useRef(false);
  const [visible, setVisible] = useState(true);

  useLayoutEffect(() => {
    if (preview) {
      setPreview?.(true);
      return () => setPreview?.(false);
    }
  }, [preview, setPreview]);

  useLayoutEffect(() => {
    if (preview || shown.current) {
      return;
    }
    const subscription = AppState.addEventListener("change", (state) => {
      if (!shown.current && state !== "active") {
        onClose();
      }
    });
    return () => subscription.remove();
  }, [preview, onClose]);

  return {
    visible,
    onShow() {
      if (!shown.current) {
        shown.current = true;
        reader?.onShow();
      }
    },
    dismiss() {
      // Only iOS reports the end of the fade via onDismiss.
      if (Platform.OS === "ios" && shown.current) {
        setVisible(false);
      } else {
        onClose();
      }
    },
  };
}

/** Preview and public reading share the same slide, attribution and frame. */
export function AnnouncementCard(props: Readonly<AnnouncementCardProps>) {
  const { message, reader } = props;
  const { visible, onShow, dismiss: onClose } = useCardPresentation(props);
  const { colors, reducedMotion, scheme } = useTheme();
  const { fontScale, height } = useWindowDimensions();
  const maxBylineHeight = Math.min(
    tokens.typography.label.lineHeight * fontScale * 4,
    height / 3,
  );
  const [index, setIndex] = useState(0);
  const { images } = message;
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
  const paged = images.length > 1;
  const gallery = useGalleryLayout(images[0], height);
  const swipe = useAnnouncementSwipe(
    paged ? gallery.page : undefined,
    reducedMotion,
    onClose,
  );

  function showImage(next: number) {
    if (next !== index && images[next]) {
      setIndex(next);
      swipe.story.ref.current?.scrollTo({ y: 0, animated: false });
    }
  }

  return (
    <Modal
      testID="announcement-modal"
      visible={visible}
      onShow={onShow}
      onDismiss={props.onClose}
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
                    accessibilityViewIsModal
                    onAccessibilityEscape={onClose}
                    style={[styles.card, announcementSurface[scheme].card]}
                  >
                    <View style={styles.toolbar}>
                      <ScrollView
                        {...hiddenScrollIndicators}
                        {...swipe.byline}
                        style={{ flex: 1, maxHeight: maxBylineHeight }}
                        alwaysBounceVertical={false}
                      >
                        <Text
                          style={[
                            tokens.typography.label,
                            {
                              color: announcementSurface[scheme].byline,
                            },
                          ]}
                        >
                          {sponsor ? "Sponsorisé par " : "Annonce "}
                          <Text style={{ color: colors.text }}>
                            {sponsor || "Blockout"}
                          </Text>
                        </Text>
                      </ScrollView>
                      <IconButton label="Fermer l’annonce" onPress={onClose}>
                        <X
                          accessible={false}
                          color={colors.icon}
                          size={tokens.size.icon.sm}
                        />
                      </IconButton>
                    </View>
                    <ScrollView
                      {...hiddenScrollIndicators}
                      style={styles.story}
                      {...swipe.story}
                      alwaysBounceVertical={false}
                    >
                      <Carousel
                        scroll={swipe.pager}
                        gallery={gallery}
                        id={reader?.id}
                        images={images}
                        index={index}
                        onSelect={showImage}
                        title={title}
                      />
                      {!!text && (
                        <Text
                          accessibilityLiveRegion="polite"
                          style={[
                            tokens.typography.body,
                            styles.copy,
                            { color: colors.text },
                            !!title && !paged && styles.afterTitle,
                          ]}
                        >
                          {text}
                        </Text>
                      )}
                    </ScrollView>
                    <ScrollView
                      {...hiddenScrollIndicators}
                      {...swipe.footer}
                      alwaysBounceVertical={false}
                      style={[styles.footer, { maxHeight: height / 3 }]}
                      contentContainerStyle={styles.action}
                    >
                      <AnnouncementAction
                        message={message}
                        reader={reader}
                        onClose={onClose}
                      />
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

/** Keep handoff feedback inside the modal and leave the preview inert. */
function AnnouncementAction({
  message,
  reader,
  onClose,
}: Readonly<Pick<AnnouncementCardProps, "message" | "reader" | "onClose">>) {
  const url = message.url?.trim();
  const destination = reader && safeWebsite(url);
  const { open, pending } = useNativeHandoff(
    destination,
    undefined,
    reader?.onLink,
  );
  return (
    <Button
      fullWidth
      label={message.actionLabel?.trim() || defaultActionLabel(!!url)}
      trailingIcon={url ? ArrowUpRight : undefined}
      loading={pending}
      onPress={reader && (destination ? open : onClose)}
    />
  );
}

/** Only the photo owns the gesture. Its page travels all the way to the card edges. */
function useGalleryLayout(
  first: AnnouncementImageResponse | undefined,
  height: number,
) {
  const [width, setWidth] = useState(0);
  const aspectRatio = first ? first.width / first.height : 1;
  const maxWidth = Math.max(172, height - 370) * aspectRatio;
  return {
    aspectRatio,
    setWidth,
    page: {
      width,
      paddingHorizontal: Math.max(inset, (width - maxWidth) / 2),
      paddingVertical: frameGutter,
    },
  };
}

/** Each page moves its own frame, sized from the first image even if it fails. */
function Carousel({
  scroll,
  gallery: { page, aspectRatio, setWidth },
  id,
  images,
  index,
  onSelect,
  title,
}: Readonly<{
  scroll: ReturnType<typeof useAnnouncementSwipe>["pager"];
  gallery: ReturnType<typeof useGalleryLayout>;
  id?: string;
  title?: string;
  images: AnnouncementImageResponse[];
  index: number;
  onSelect(index: number): void;
}>) {
  const { colors, reducedMotion } = useTheme();
  const pager = scroll.ref;
  const movingByArrow = useRef(false);
  const { width } = page;
  // Keep visited pages mounted and start just one image ahead of the reader.
  const [furthest, setFurthest] = useState(0);
  if (index > furthest) {
    setFurthest(index);
  }
  const frame = { aspectRatio, boxShadow: colors.card.nestedShadow };
  const count = images.length;

  function goTo(next: number) {
    movingByArrow.current = true;
    pager.current?.scrollTo({ x: next * width, animated: !reducedMotion });
    onSelect(next);
  }

  return (
    <>
      {count > 0 && (
        <ScrollView
          {...hiddenScrollIndicators}
          {...scroll}
          horizontal
          pagingEnabled
          directionalLockEnabled
          bounces={false}
          scrollEnabled={count > 1}
          onLayout={({ nativeEvent }) => setWidth(nativeEvent.layout.width)}
          style={styles.pager}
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
              style={page}
              accessibilityElementsHidden={i !== index}
              importantForAccessibility={
                i === index ? "auto" : "no-hide-descendants"
              }
            >
              {i > furthest + 1 ? (
                <View
                  style={[
                    styles.media,
                    frame,
                    { backgroundColor: colors.skeleton },
                  ]}
                />
              ) : id ? (
                <ReaderMedia id={id} image={image} style={frame} />
              ) : (
                <AnnouncementMedia image={image} style={frame} />
              )}
            </View>
          ))}
        </ScrollView>
      )}
      {(!!title || count > 1) && (
        <View style={[styles.headingRow, count > 0 && styles.belowMedia]}>
          {!!title && (
            <Text
              accessibilityRole="header"
              accessibilityLiveRegion="polite"
              style={[
                tokens.typography.heading,
                styles.title,
                { color: colors.text },
              ]}
            >
              {title}
            </Text>
          )}
          {count > 1 && (
            <View style={styles.controls}>
              <CarouselArrow
                icon={ChevronLeft}
                label="Image précédente"
                disabled={index === 0}
                onPress={() => goTo(index - 1)}
              />
              <Text
                accessibilityLiveRegion="polite"
                accessibilityLabel={`Image ${index + 1} sur ${count}`}
                style={[tokens.typography.label, { color: colors.text }]}
              >
                {index + 1} / {count}
              </Text>
              <CarouselArrow
                icon={ChevronRight}
                label="Image suivante"
                disabled={index === count - 1}
                onPress={() => goTo(index + 1)}
              />
            </View>
          )}
        </View>
      )}
    </>
  );
}

const { inset, frameGutter, copyGap } = tokens.layout.announcement;
// Center the bare close icon in the same space on both platforms.
const closeInset =
  (tokens.layout.header + tokens.spacing.sm - tokens.touch.minimum) / 2;
const controlSize = tokens.touch.minimum - 2 * tokens.spacing.sm;

const styles = StyleSheet.create({
  center: { flex: 1, justifyContent: "center", padding: tokens.spacing.screen },
  card: {
    padding: 0,
    gap: 0,
    borderWidth: 0,
    maxHeight: "100%",
    flexShrink: 1,
  },
  toolbar: {
    flexDirection: "row",
    alignItems: "center",
    paddingTop: closeInset,
    paddingRight: closeInset,
    paddingBottom: closeInset - frameGutter,
    paddingLeft: inset,
  },
  control: {
    width: controlSize,
    height: controlSize,
    borderWidth: tokens.border.thin,
    borderRadius: tokens.radius.full,
    alignItems: "center",
    justifyContent: "center",
  },
  story: { flexGrow: 0, flexShrink: 1 },
  copy: { paddingHorizontal: inset },
  footer: { flexGrow: 0, flexShrink: 0 },
  action: {
    padding: inset,
  },
  // Keep the frame gap outside the reversed wrapping row. Arrows already reserve a full touch target.
  belowMedia: { marginTop: inset - frameGutter },
  afterTitle: { marginTop: copyGap },
  headingRow: {
    flexDirection: "row",
    flexWrap: "wrap-reverse",
    alignItems: "center",
    justifyContent: "center",
    paddingHorizontal: inset,
    columnGap: inset,
  },
  title: { flexGrow: 1, maxWidth: "100%" },
  media: {
    overflow: "hidden",
    alignItems: "center",
    justifyContent: "center",
    borderRadius: tokens.media.radius.profile,
  },
  pager: { width: "100%", flexGrow: 0 },
  controls: {
    marginHorizontal: -tokens.spacing.sm,
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "center",
  },
});
