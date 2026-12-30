import type { ReactNode } from "react";
import { StyleSheet, useWindowDimensions, View } from "react-native";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";

const { media } = tokens.size;

/** Keep the two logos, the team names and the receipt aligned while labels grow. */
export function NotificationRow({
  homeLogo,
  awayLogo,
  children,
  details,
}: Readonly<{
  homeLogo: ReactNode;
  awayLogo: ReactNode;
  children: ReactNode;
  details: ReactNode;
}>) {
  const { colors } = useTheme();
  const edge = { borderColor: colors.border };
  const { width, fontScale } = useWindowDimensions();
  const stacked = width / fontScale < tokens.layout.width.compact;
  return (
    <View style={styles.row}>
      <View style={styles.logos} aria-hidden>
        <View style={[styles.logo, edge]}>{homeLogo}</View>
        <View style={[styles.logo, styles.away, edge]}>{awayLogo}</View>
      </View>
      <View style={[styles.content, !stacked && styles.inline]}>
        <View style={!stacked && styles.copy}>{children}</View>
        {details && (
          <View style={stacked ? styles.stackedDetails : styles.details}>
            {details}
          </View>
        )}
      </View>
    </View>
  );
}

export const notificationLogoSize = media.match - tokens.border.thin * 2;

const styles = StyleSheet.create({
  row: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
    paddingVertical: tokens.spacing.tight,
  },
  logos: {
    width: media.entity,
    height: media.entity,
    alignItems: "flex-start",
  },
  logo: { borderWidth: tokens.border.thin, borderRadius: tokens.radius.full },
  away: { position: "absolute", bottom: 0, end: 0 },
  content: { flex: 1, gap: tokens.spacing.sm },
  inline: { flexDirection: "row", alignItems: "center" },
  copy: { flex: 1, minWidth: 0 },
  stackedDetails: {
    flexDirection: "row",
    flexWrap: "wrap",
    alignItems: "center",
    gap: tokens.spacing.sm,
  },
  details: {
    minWidth: tokens.sporting.calendar.badgeWidth + tokens.spacing.optical,
    maxWidth: "44%",
    alignItems: "center",
    gap: tokens.spacing.xs,
  },
});
