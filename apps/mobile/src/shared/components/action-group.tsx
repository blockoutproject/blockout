import { Children, useState, type PropsWithChildren } from "react";
import { StyleSheet, useWindowDimensions, View } from "react-native";
import { tokens } from "@/shared/theme/tokens";

/** Stack by default. Adaptive pairs wrap at their container's width and stack for enlarged text. */
export function ActionGroup({
  children,
  adaptive = false,
}: Readonly<PropsWithChildren<{ adaptive?: boolean | "spaced" }>>) {
  const { fontScale } = useWindowDimensions();
  const [fits, setFits] = useState(true);
  const spaced = adaptive === "spaced";
  const horizontal = adaptive && fontScale <= 1 && (!spaced || fits);
  return (
    <View
      onLayout={
        spaced
          ? ({ nativeEvent }) => setFits(nativeEvent.layout.width >= pairWidth)
          : undefined
      }
      style={[
        styles.group,
        horizontal && styles.row,
        horizontal && spaced && styles.spaced,
      ]}
    >
      {adaptive && !spaced
        ? Children.map(children, (child) =>
            child == null ? null : (
              <View style={horizontal && styles.column}>{child}</View>
            ),
          )
        : children}
    </View>
  );
}

// A native sheet may be narrower than the window. Only the space between its insets is usable.
const pairWidth = 2 * tokens.layout.actions.minColumnWidth + tokens.spacing.md;

const styles = StyleSheet.create({
  group: { gap: tokens.layout.actions.gap },
  row: { flexDirection: "row", flexWrap: "wrap" },
  spaced: { justifyContent: "space-between", gap: tokens.spacing.md },
  column: {
    flexBasis: tokens.layout.actions.minColumnWidth,
    flexGrow: 1,
    flexShrink: 1,
  },
});
