import { Children, type PropsWithChildren } from "react";
import { StyleSheet, useWindowDimensions, View } from "react-native";
import { tokens } from "@/shared/theme/tokens";

/** Stack by default. Adaptive pairs wrap at their container's width and stack for enlarged text. */
export function ActionGroup({
  children,
  adaptive = false,
}: Readonly<PropsWithChildren<{ adaptive?: boolean }>>) {
  const { fontScale } = useWindowDimensions();
  return (
    <View style={[styles.group, adaptive && styles.row]}>
      {adaptive
        ? Children.map(children, (child) =>
            child == null ? null : (
              <View style={[styles.column, fontScale > 1 && styles.expanded]}>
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
  column: { flexBasis: tokens.layout.actions.minColumnWidth, flexGrow: 1 },
  expanded: { flexBasis: "100%" },
});
