import { Image } from "expo-image";
import {
  ArrowUpRight,
  ChevronLeft,
  ChevronRight,
  type LucideIcon,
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
          cachePolicy="none"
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
      <View
        style={[
          styles.control,
          scheme === "dark" ? styles.darkControl : styles.lightControl,
        ]}
      >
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
  reader,
  onClose,
}: Readonly<AnnouncementCardProps>) {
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
  const swipe = useAnnouncementSwipe(
    paged ? styles.page : undefined,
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
                    accessibilityViewIsModal
                    onAccessibilityEscape={onClose}
                    style={[styles.card, styles[scheme]]}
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
                              color: scheme === "dark" ? "#ECEBF4" : "#484752",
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

/** Each page moves its own frame, sized from the first image even if it fails. */
function Carousel({
  scroll,
  id,
  images,
  index,
  onSelect,
  title,
}: Readonly<{
  scroll: ReturnType<typeof useAnnouncementSwipe>["pager"];
  id?: string;
  title?: string;
  images: AnnouncementImageResponse[];
  index: number;
  onSelect(index: number): void;
}>) {
  const { colors, reducedMotion } = useTheme();
  const pager = scroll.ref;
  const movingByArrow = useRef(false);
  const { height } = useWindowDimensions();
  const [width, setWidth] = useState(0);
  // Keep visited pages mounted and start just one image ahead of the reader.
  const [furthest, setFurthest] = useState(0);
  if (index > furthest) {
    setFurthest(index);
  }
  const first = images[0];
  const aspectRatio = first && first.width / first.height;
  const maxHeight = Math.max(172, height - 370);
  const frame = { aspectRatio, boxShadow: colors.nestedCardShadow };
  const count = images.length;

  function goTo(next: number) {
    movingByArrow.current = true;
    pager.current?.scrollTo({ x: next * width, animated: !reducedMotion });
    onSelect(next);
  }

  return (
    <>
      {!!first && (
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
            styles.pager,
            { maxWidth: maxHeight * aspectRatio + 2 * inset },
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
              style={[styles.page, { width }]}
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
        <View style={[styles.headingRow, count === 1 && styles.blockGap]}>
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

const inset = tokens.spacing.md;
// Center the bare close icon in the same space on both platforms.
const closeInset =
  (tokens.layout.header + tokens.spacing.sm - tokens.touch.minimum) / 2;
const controlSize = tokens.touch.minimum - 2 * tokens.spacing.sm;

// Fade each color to its transparent shade to keep the center clear.
function pearlSurface(dark: boolean) {
  const blue = dark ? "#455888" : "#AFCCFC";
  const lilac = dark ? "#705892" : "#CEBAF3";
  const mint = dark ? "#25545C" : "#98E3DD";
  const peach = dark ? "#975E4E" : "#FFCDAF";
  const rose = dark ? "#77395A" : "#FFD1D8";
  const shine = dark ? "#EEE5FF20" : "#FFFFFF";
  return {
    backgroundColor: dark ? "#1D1E26" : "#FAF9F7",
    boxShadow: dark
      ? "inset 0px 1.5px 1.5px #FFFFFF42, inset 0px -2px 3px #0304146B, inset 1px 0px 2px #E6F3FF19, 0px 3px 6px #00000033, 0px 12px 30px #00000040"
      : "inset 0px 1.5px 1.5px #FFFFFFEE, inset 0px -2px 3px #332B521F, inset 1px 0px 2px #FFFFFF70, 0px 3px 6px #151E341C, 0px 12px 30px #151E342E",
    backgroundImage: [
      `radial-gradient(ellipse 42% 16% at 20% 0%, ${shine}, #FFFFFF00)`,
      `radial-gradient(ellipse 54% 17% at 100% -1%, ${blue}, ${blue}00)`,
      `radial-gradient(ellipse 41% 15% at 65% -4%, ${lilac}, ${lilac}00)`,
      `radial-gradient(ellipse 30% 20% at -5% 7%, ${mint}, ${mint}00)`,
      `radial-gradient(ellipse 18% 52% at -3% 60%, ${lilac}, ${lilac}00)`,
      `radial-gradient(ellipse 19% 34% at 104% 39%, ${mint}, ${mint}00)`,
      `radial-gradient(ellipse 33% 24% at 99% 101%, ${peach}, ${peach}00)`,
      `radial-gradient(ellipse 59% 21% at 78% 105%, ${rose}, ${rose}00)`,
      `radial-gradient(ellipse 35% 20% at 6% 104%, ${blue}, ${blue}00)`,
    ].join(", "),
  };
}

const styles = StyleSheet.create({
  center: { flex: 1, justifyContent: "center", padding: tokens.spacing.screen },
  card: {
    padding: 0,
    gap: 0,
    borderWidth: 0,
    maxHeight: "100%",
    flexShrink: 1,
  },
  light: pearlSurface(false),
  dark: pearlSurface(true),
  toolbar: {
    flexDirection: "row",
    alignItems: "center",
    paddingTop: closeInset,
    paddingRight: closeInset,
    paddingBottom: closeInset - tokens.spacing.xs,
    paddingLeft: inset,
  },
  lightControl: { backgroundColor: "#FFFFFFA6", borderColor: "#18112E16" },
  darkControl: { backgroundColor: "#FFFFFF16", borderColor: "#FFFFFF22" },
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
  afterTitle: { marginTop: tokens.spacing.xs },
  blockGap: { paddingTop: tokens.spacing.md },
  headingRow: {
    flexDirection: "row",
    flexWrap: "wrap-reverse",
    alignItems: "center",
    justifyContent: "center",
    paddingHorizontal: inset,
    paddingTop: tokens.spacing.xs,
    columnGap: inset,
  },
  title: { flexGrow: 1, maxWidth: "100%" },
  media: {
    overflow: "hidden",
    alignItems: "center",
    justifyContent: "center",
    borderRadius: tokens.media.radius.profile,
  },
  pager: { width: "100%", alignSelf: "center", flexGrow: 0 },
  page: {
    paddingHorizontal: inset,
    paddingVertical: tokens.spacing.xs,
  },
  controls: {
    marginHorizontal: -tokens.spacing.sm,
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "center",
  },
});
