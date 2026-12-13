import { Children, type PropsWithChildren } from "react";
import { StyleSheet, useWindowDimensions, View } from "react-native";
import { tokens } from "@/shared/theme/tokens";

/** Give each fact a full line when two columns no longer fit the card or text scale. */
export function CollectionValues({ children }: PropsWithChildren) {
  const { fontScale } = useWindowDimensions();
  return (
    <View style={collectionLayout.values}>
      {Children.map(children, (child) => (
        <View
          style={
            fontScale > 1 ? collectionLayout.full : collectionLayout.column
          }
        >
          {child}
        </View>
      ))}
    </View>
  );
}

export const collectionLayout = StyleSheet.create({
  values: {
    flexDirection: "row",
    flexWrap: "wrap",
    gap: tokens.spacing.sm,
  },
  // Align dates and result counts with the control's adaptive pair, up to two per row.
  column: {
    flexBasis: tokens.layout.actions.minColumnWidth,
    minWidth: "45%",
    flexGrow: 1,
    flexShrink: 1,
  },
  full: { width: "100%" },
  // Move a status intact to a new line before either label shrinks.
  heading: {
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "space-between",
    flexWrap: "wrap",
    gap: tokens.spacing.sm,
  },
  badge: { flexShrink: 0, maxWidth: "100%" },
  catalogueSummary: { gap: tokens.spacing.xl, marginBottom: tokens.spacing.sm },
  catalogueCard: { gap: tokens.spacing.sm },
  catalogueRow: {
    minHeight: tokens.touch.minimum,
    justifyContent: "center",
    paddingVertical: tokens.spacing.sm,
    marginBottom: tokens.spacing.sm,
  },
});
