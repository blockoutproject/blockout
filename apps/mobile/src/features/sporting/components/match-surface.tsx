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

/** Standalone match panels share a single edge, including read-only summaries. */
export function MatchSurface({
  revealBlock,
  children,
}: Readonly<PropsWithChildren<{ revealBlock?: string }>>) {
  const { colors } = useTheme();
  const style = [styles.surface, colors.card.raised];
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
