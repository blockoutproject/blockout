import type { PropsWithChildren } from "react";
import { StyleSheet, View } from "react-native";
import type { SportingDivisionResponse } from "../../../../.generated/schemas/index.zod";
import { divisionBorderColor } from "../presentation";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { RevealSection } from "@/shared/components/section-content-reveal";

/** The score and stream panels share identical content bounds. */
export const matchPanelContent = {
  padding: tokens.layout.surface.inset,
  gap: tokens.layout.surface.gap,
};

/** Match surfaces share the current division border. Content owns its internal insets. */
export interface MatchSurfaceProps extends PropsWithChildren {
  division?: SportingDivisionResponse;
  /** Applies the standard card shadow to a match consultation panel. */
  raised?: boolean;
  revealBlock?: string;
}

/** Clips its content to the rounded outline while the main card's shadow sits outside it. */
export function MatchSurface({
  division,
  raised = false,
  revealBlock,
  children,
}: Readonly<MatchSurfaceProps>) {
  const { colors } = useTheme();
  const style = [
    styles.surface,
    {
      backgroundColor: colors.surface,
      boxShadow: raised ? colors.cardShadow : undefined,
    },
  ];
  const content = (
    <>
      {children}
      <View
        pointerEvents="none"
        accessible={false}
        style={[
          styles.stroke,
          { borderColor: divisionBorderColor(colors, division?.color) },
        ]}
      />
    </>
  );
  return revealBlock ? (
    <RevealSection sectionKey={revealBlock} style={style}>
      {content}
    </RevealSection>
  ) : (
    <View style={style}>{content}</View>
  );
}

const styles = StyleSheet.create({
  surface: {
    borderRadius: tokens.radius.panel,
    overflow: "hidden",
  },
  // The inside stroke overlays content and preserves the width of its slots.
  stroke: {
    ...StyleSheet.absoluteFill,
    borderWidth: tokens.border.thin,
    borderRadius: tokens.radius.panel,
  },
});
