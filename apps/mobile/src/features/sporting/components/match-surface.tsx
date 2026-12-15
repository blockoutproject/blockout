import type { PropsWithChildren } from "react";
import { StyleSheet, View } from "react-native";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { RevealSection } from "@/shared/components/section-content-reveal";

/** The score and stream panels share identical content bounds. */
export const matchPanelContent = {
  padding: tokens.layout.surface.inset,
  gap: tokens.layout.surface.gap,
};

/** Consultation panels are raised. Embedded match summaries use the flat row surface. */
export interface MatchSurfaceProps extends PropsWithChildren {
  raised?: boolean;
  revealBlock?: string;
}

export function MatchSurface({
  raised = false,
  revealBlock,
  children,
}: Readonly<MatchSurfaceProps>) {
  const { colors } = useTheme();
  const style = [
    styles.surface,
    raised ? colors.card.raised : colors.card.match,
  ];
  return revealBlock ? (
    <RevealSection sectionKey={revealBlock} style={style}>
      {children}
    </RevealSection>
  ) : (
    <View style={style}>{children}</View>
  );
}

const styles = StyleSheet.create({
  surface: {
    borderRadius: tokens.radius.panel,
    overflow: "hidden",
  },
});
