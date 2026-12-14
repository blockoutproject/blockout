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

export function defaultActionLabel(hasLink: boolean) {
  return hasLink ? "En savoir plus" : "Compris";
}

/** Preview supplies no handler. The reader owns dismissal and external navigation. */
export function AnnouncementAction({
  message,
  onPress,
  loading,
}: Readonly<{
  message: AnnouncementMessageResponse;
  onPress?: () => void;
  loading?: boolean;
}>) {
  const hasLink = !!message.url?.trim();
  return (
    <Button
      fullWidth
      label={message.actionLabel?.trim() || defaultActionLabel(hasLink)}
      trailingIcon={hasLink ? ArrowUpRight : undefined}
      disabled={!onPress}
      loading={loading}
      onPress={onPress}
    />
  );
}

function CardControl({
  icon: Icon,
  ...action
}: Readonly<ActionProps & { icon: LucideIcon }>) {
  const { colors, scheme } = useTheme();
  const close = Icon === X;
  return (
    <IconButton {...action}>
      <View
        style={[
          styles.control,
          scheme === "dark" ? styles.darkControl : styles.lightControl,
          close && scheme === "dark" && styles.darkClose,
        ]}
      >
        <Icon
          accessible={false}
          color={colors.icon}
          size={close ? tokens.size.icon.sm : tokens.size.icon.md}
        />
      </View>
    </IconButton>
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
  const url = message.url?.trim();
  const secondary = [tokens.typography.body, { color: colors.secondaryText }];
  const paged = images.length > 1;
  const swipe = useAnnouncementSwipe(paged, reducedMotion, onClose);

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
                      <CardControl
                        icon={X}
                        label="Fermer l’annonce"
                        onPress={onClose}
                      />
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
                      <View style={[styles.inset, !text && styles.blockGap]}>
                        {!!text && (
                          <Text
                            accessibilityLiveRegion="polite"
                            style={[
                              tokens.typography.body,
                              { color: colors.text },
                              !!title && !paged && styles.afterTitle,
                            ]}
                          >
                            {text}
                          </Text>
                        )}
                        {reader ? (
                          <ReaderAction
                            message={message}
                            onLink={reader.onLink}
                            onClose={onClose}
                          />
                        ) : (
                          <>
                            <AnnouncementAction message={message} />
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
                          </>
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

/** All pages occupy the first image's frame, including a failed first image. */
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
  const first = images[0];
  const aspectRatio = first && first.width / first.height;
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
      {!!first && (
        <View style={styles.poster}>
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
                backgroundColor: colors.mediaPlaceholder,
                boxShadow: colors.nestedCardShadow,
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
                nativeEvent.contentOffset.x /
                  nativeEvent.layoutMeasurement.width,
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
              <CardControl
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
              <CardControl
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

const inset = tokens.layout.surface.inset;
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
    minHeight: tokens.layout.header,
    paddingLeft: inset,
    paddingRight: tokens.spacing.sm,
  },
  lightControl: { backgroundColor: "#FFFFFFA6", borderColor: "#18112E16" },
  darkControl: { backgroundColor: "#FFFFFF16", borderColor: "#FFFFFF22" },
  darkClose: { backgroundColor: "#555E78" },
  control: {
    width: controlSize,
    height: controlSize,
    borderWidth: tokens.border.thin,
    borderRadius: tokens.radius.full,
    alignItems: "center",
    justifyContent: "center",
  },
  story: { flexGrow: 0, flexShrink: 1 },
  inset: {
    paddingHorizontal: inset,
    paddingBottom: inset,
    gap: tokens.spacing.md,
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
  poster: {
    marginHorizontal: tokens.spacing.sm,
    marginVertical: tokens.spacing.optical,
  },
  frame: {
    width: "100%",
    alignSelf: "center",
    flexGrow: 0,
    borderRadius: tokens.media.radius.profile,
    overflow: "hidden",
  },
  controls: {
    marginHorizontal: -tokens.spacing.sm,
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "center",
  },
});
