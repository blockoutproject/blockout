import { Children, type PropsWithChildren } from "react";
import { StyleSheet, useWindowDimensions, View } from "react-native";
import { tokens } from "@/shared/theme/tokens";

/** Stack by default. Adaptive pairs wrap at their container's width and stack for enlarged text. */
export function ActionGroup({
  children,
  adaptive = false,
}: Readonly<PropsWithChildren<{ adaptive?: boolean | "spaced" }>>) {
  const { width, fontScale } = useWindowDimensions();
  const spaced = adaptive === "spaced";
  const horizontal =
    adaptive &&
    fontScale <= 1 &&
    (!spaced || width >= tokens.layout.width.compact);
  return (
    <View
      style={[
        styles.group,
        horizontal && styles.row,
        horizontal && spaced && styles.spaced,
      ]}
    >
      {adaptive
        ? Children.map(children, (child) =>
            child == null ? null : (
              <View
                style={horizontal && (spaced ? styles.slot : styles.column)}
              >
                {child}
              </View>
            ),
          )
        : children}
    </View>
  );
}

const styles = StyleSheet.create({
  group: { gap: tokens.layout.actions.gap },
  row: { flexDirection: "row", flexWrap: "wrap" },
  spaced: { justifyContent: "space-between" },
  slot: { minWidth: tokens.layout.actions.minColumnWidth },
  column: {
    flexBasis: tokens.layout.actions.minColumnWidth,
    flexGrow: 1,
    flexShrink: 1,
  },
});
