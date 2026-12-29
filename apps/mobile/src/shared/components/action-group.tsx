import { Children, useState, type PropsWithChildren } from "react";
import { StyleSheet, useWindowDimensions, View } from "react-native";
import { tokens } from "@/shared/theme/tokens";

/** Stack by default. Adaptive pairs wrap at their container's width and stack for enlarged text. */
export function ActionGroup({
  children,
  adaptive = false,
}: Readonly<PropsWithChildren<{ adaptive?: boolean | "spread" }>>) {
  const { fontScale } = useWindowDimensions();
  const horizontal = adaptive && fontScale <= 1;
  const [narrow, setNarrow] = useState(false);
  if (adaptive === "spread") {
    const { gap, minColumnWidth } = tokens.layout.actions;
    return (
      <View
        onLayout={({ nativeEvent }) =>
          setNarrow(nativeEvent.layout.width < 2 * minColumnWidth + gap)
        }
        style={[styles.group, horizontal && !narrow && styles.spread]}
      >
        {children}
      </View>
    );
  }
  return (
    <View style={[styles.group, horizontal && styles.row]}>
      {adaptive
        ? Children.map(children, (child) =>
            child == null ? null : (
              <View style={horizontal && styles.column}>{child}</View>
            ),
          )
        : children}
    </View>
  );
}

const styles = StyleSheet.create({
  group: { gap: tokens.layout.actions.gap },
  row: { flexDirection: "row", flexWrap: "wrap" },
  spread: { flexDirection: "row", justifyContent: "space-between" },
  column: {
    flexBasis: tokens.layout.actions.minColumnWidth,
    flexGrow: 1,
    flexShrink: 1,
  },
});
