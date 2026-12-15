import type { LayoutChangeEvent, ScrollViewInstance } from "react-native";
import {
  GestureStateManager,
  usePanGesture,
  type TouchData,
} from "react-native-gesture-handler";
import {
  measure,
  useAnimatedRef,
  useAnimatedStyle,
  useSharedValue,
  withTiming,
} from "react-native-reanimated";
import { scheduleOnRN } from "react-native-worklets";
import { tokens } from "@/shared/theme/tokens";

const rest = { x: 0, y: 0, tilt: 0, opacity: 1 };

interface GalleryPadding {
  paddingHorizontal: number;
  paddingVertical: number;
}

function contains(
  frame: ReturnType<typeof measure>,
  point: TouchData,
  padding?: GalleryPadding,
) {
  "worklet";
  const x = padding?.paddingHorizontal ?? 0;
  const y = padding?.paddingVertical ?? 0;
  return (
    frame &&
    point.absoluteX >= frame.pageX + x &&
    point.absoluteX <= frame.pageX + frame.width - x &&
    point.absoluteY >= frame.pageY + y &&
    point.absoluteY <= frame.pageY + frame.height - y
  );
}

function useScrollRegion() {
  const ref = useAnimatedRef<ScrollViewInstance>();
  const contentHeight = useSharedValue(0);
  return {
    ref,
    onContentSizeChange: (_: number, height: number) =>
      contentHeight.set(height),
    canScroll(point: TouchData) {
      "worklet";
      const frame = measure(ref);
      return (
        frame &&
        contains(frame, point) &&
        contentHeight.get() > frame.height + 1
      );
    },
  };
}

/** Give each drag to exactly one owner before the nested native scroll views start. */
export function useAnnouncementSwipe(
  gallery: GalleryPadding | undefined,
  reducedMotion: boolean,
  onClose: () => void,
) {
  const { canScroll: scrollStory, ...story } = useScrollRegion();
  const { canScroll: scrollByline, ...byline } = useScrollRegion();
  const { canScroll: scrollFooter, ...footer } = useScrollRegion();
  const pager = useAnimatedRef<ScrollViewInstance>();
  const size = useSharedValue({ width: 0, height: 0 });
  const pivot = useSharedValue(0);
  const start = useSharedValue<TouchData | null>(null);
  const offset = useSharedValue(rest);

  const gesture = usePanGesture({
    testID: "announcement-swipe",
    maxPointers: 1,
    manualActivation: true,
    onTouchesDown: ({ allTouches }) => {
      "worklet";
      start.set(allTouches[0]);
    },
    onTouchesMove: ({ handlerTag, allTouches }) => {
      "worklet";
      const from = start.get();
      if (!from || !allTouches[0]) {
        return;
      }
      const dx = allTouches[0].absoluteX - from.absoluteX;
      const dy = allTouches[0].absoluteY - from.absoluteY;
      if (Math.hypot(dx, dy) < 7) {
        return;
      }
      start.set(null);
      const horizontal = Math.abs(dx) > 1.45 * Math.abs(dy);
      const scrolling = horizontal
        ? gallery &&
          contains(measure(story.ref), from) &&
          contains(measure(pager), from, gallery)
        : scrollStory(from) || scrollByline(from) || scrollFooter(from);
      if (scrolling) {
        GestureStateManager.fail(handlerTag);
        return;
      }
      pivot.set(0.5 - from.y / Math.max(1, size.get().height));
      GestureStateManager.activate(handlerTag);
    },
    onUpdate: ({ translationX: x, translationY: y }) => {
      "worklet";
      if (!reducedMotion) {
        const tilt = Math.max(-8, Math.min(8, x * pivot.get() * 0.12));
        offset.set({ x, y, tilt, opacity: 1 });
      }
    },
    onDeactivate: ({
      canceled,
      translationX: x,
      translationY: y,
      velocityX,
      velocityY,
    }) => {
      "worklet";
      const distance = Math.hypot(x, y);
      const { width, height } = size.get();
      const outward = x * velocityX + y * velocityY;
      const dismiss =
        !canceled &&
        width > 0 &&
        (distance >= width * 0.26 ||
          (distance >= 36 && outward > 650 * distance));
      if (reducedMotion) {
        if (dismiss) {
          scheduleOnRN(onClose);
        }
        return;
      }
      const travel = dismiss ? 1 + Math.hypot(width, height) / distance : 0;
      const target = dismiss
        ? {
            x: x * travel,
            y: y * travel,
            tilt: ((pivot.get() * x) / distance) * 30,
            opacity: 0,
          }
        : rest;
      offset.set(
        withTiming(
          target,
          { duration: tokens.motion.compact.duration },
          (finished) => {
            if (finished && dismiss) {
              scheduleOnRN(onClose);
            }
          },
        ),
      );
    },
  });

  const style = useAnimatedStyle(() => {
    const { x, y, tilt, opacity } = reducedMotion ? rest : offset.get();
    return {
      opacity,
      transform: [
        { translateX: x },
        { translateY: y },
        { rotate: `${tilt}deg` },
      ],
    };
  });

  const scrim = useAnimatedStyle(() => {
    const { x, y } = offset.get();
    return {
      opacity: reducedMotion ? 1 : Math.max(0.24, 1 - Math.hypot(x, y) / 280),
    };
  });
  return {
    gesture,
    style,
    scrim,
    onLayout: ({ nativeEvent }: LayoutChangeEvent) =>
      size.set(nativeEvent.layout),
    story: { ...story, requireToFail: gesture },
    byline: { ...byline, requireToFail: gesture },
    footer: { ...footer, requireToFail: gesture },
    pager: { ref: pager, requireToFail: gesture },
  };
}
