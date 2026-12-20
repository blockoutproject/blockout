import { cloneElement, createContext, useContext } from "react";
import {
  StyleSheet,
  type ScrollViewProps,
  type StyleProp,
  type ViewStyle,
} from "react-native";
import type { ScrollViewMarkerProps } from "react-native-screens/experimental";
import type { SharedValue } from "react-native-reanimated";

/** Pinned controls supply clearance. Only custom chrome needs the scroll offset. */
export const PageScrollContext = createContext<{
  offset?: SharedValue<number>;
  scrollEdgeEffects?: ScrollViewMarkerProps["scrollEdgeEffects"];
  contentInset: number;
  stickyInset?: number;
  minContentHeight?: number;
} | null>(null);

/** Reserves chrome inside each native scroller while keeping its own scroll and refresh events. */
export function usePageScrollBinding(
  style: StyleProp<ViewStyle>,
  refreshControl?: ScrollViewProps["refreshControl"],
) {
  const page = useContext(PageScrollContext);
  const contentInset = page?.contentInset ?? 0;
  const minContentHeight = page?.minContentHeight ?? 0;
  const content = StyleSheet.flatten(style);
  const padding =
    content?.paddingTop ?? content?.paddingVertical ?? content?.padding;
  return {
    offset: page?.offset,
    hasOverlay: page !== null,
    stickyInset: page?.stickyInset ?? contentInset,
    refreshControl: refreshControl
      ? cloneElement(refreshControl, {
          progressViewOffset:
            refreshControl.props.progressViewOffset ?? contentInset,
        })
      : undefined,
    clearance: {
      paddingTop: contentInset + (typeof padding === "number" ? padding : 0),
      ...(minContentHeight > 0
        ? {
            minHeight: Math.max(
              typeof content?.minHeight === "number" ? content.minHeight : 0,
              minContentHeight,
            ),
          }
        : undefined),
    },
  };
}
