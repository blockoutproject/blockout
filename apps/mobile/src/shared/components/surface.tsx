import type { ReactNode } from "react";
import { StyleSheet, View, type ViewProps } from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

type SurfaceProps = ViewProps & { raised?: boolean };

/** Shared flat group or independently raised card. */
export function Surface({
  children,
  raised = false,
  style,
  ...props
}: Readonly<SurfaceProps>) {
  const { colors } = useTheme();
  return (
    <View
      {...props}
      style={[
        styles.surface,
        raised
          ? colors.card.raised
          : {
              backgroundColor: colors.surface,
              borderColor: colors.border,
              borderWidth: tokens.border.thin,
            },
        style,
      ]}
    >
      {children}
    </View>
  );
}

/** Raised card with optional full-bleed media and inset content. */
export function RaisedCard({
  illustration,
  icon,
  actions,
  children,
  style,
  ...props
}: Readonly<
  ViewProps & {
    illustration?: ReactNode;
    icon?: ReactNode;
    actions?: ReactNode;
  }
>) {
  return (
    <Surface {...props} raised style={[styles.card, style]}>
      {illustration}
      <View style={styles.cardContent}>
        {icon}
        <View style={styles.cardCopy}>{children}</View>
        {actions}
      </View>
    </Surface>
  );
}

const styles = StyleSheet.create({
  card: { padding: 0, gap: 0 },
  cardContent: {
    padding: tokens.layout.surface.inset,
    gap: tokens.spacing.lg,
  },
  cardCopy: { gap: tokens.spacing.sm },
  surface: {
    borderRadius: tokens.radius.panel,
    padding: tokens.layout.surface.inset,
    gap: tokens.layout.surface.gap,
    overflow: "hidden",
  },
});
