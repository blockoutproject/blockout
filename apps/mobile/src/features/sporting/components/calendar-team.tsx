import { useState } from "react";
import { StyleSheet, Text, View, useWindowDimensions } from "react-native";
import type { SportingIdentityResponse } from "../../../../.generated/schemas/index.zod";
import { LogoSkeleton, Skeleton } from "@/shared/components/skeleton";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { calendarStyles } from "./calendar-styles";
import { SportingLogo } from "./sporting-identity";

const { teamLogo } = tokens.sporting.calendar;
const { fontFamily, fontSize, letterSpacing } = tokens.typography.calendarTeam;
const teamNameLines = 2;
const minimumScale = 0.6;

/** Reserve two native line boxes even for a short name or a pending team. */
export function CalendarTeam({
  identity,
}: Readonly<{ identity: SportingIdentityResponse | null }>) {
  return (
    <View style={calendarStyles.team}>
      {identity ? (
        <SportingLogo
          kind="team"
          identity={identity}
          size={teamLogo}
          themedFallback
        />
      ) : (
        <LogoSkeleton size={teamLogo} />
      )}
      <View style={styles.label}>
        <Text aria-hidden style={tokens.typography.calendarTeam}>
          {"\u00a0\n\u00a0"}
        </Text>
        {identity ? (
          <CalendarTeamName name={identity.name} />
        ) : (
          <View style={styles.placeholder}>
            <Skeleton width={84} height={13} />
          </View>
        )}
      </View>
    </View>
  );
}

/** Android disables ellipsis during fitting. Measure one extra line at the floor to choose between them. */
function CalendarTeamName({ name }: Readonly<{ name: string }>) {
  const { colors } = useTheme();
  const [truncate, setTruncate] = useState(false);
  const { fontScale } = useWindowDimensions();
  // Android measures the ellipsis in layout units. Scale the label and its ellipsis together.
  const minimumSize = { fontSize: fontSize * minimumScale * fontScale };
  return (
    <>
      <Text
        aria-hidden
        allowFontScaling={false}
        numberOfLines={teamNameLines + 1}
        textBreakStrategy="simple"
        style={[styles.name, minimumSize, styles.measure]}
        onTextLayout={({ nativeEvent }) =>
          setTruncate(nativeEvent.lines.length > teamNameLines)
        }
      >
        {name}
      </Text>
      <Text
        numberOfLines={teamNameLines}
        textBreakStrategy="simple"
        allowFontScaling={!truncate}
        adjustsFontSizeToFit={!truncate}
        minimumFontScale={minimumScale}
        style={[styles.name, truncate && minimumSize, { color: colors.text }]}
      >
        {name}
      </Text>
    </>
  );
}

const styles = StyleSheet.create({
  label: { alignSelf: "stretch" },
  placeholder: { ...StyleSheet.absoluteFill, alignItems: "center" },
  // Fitting changes glyph size but leaves an explicit line height unchanged.
  name: {
    position: "absolute",
    left: 0,
    right: 0,
    textAlign: "center",
    fontFamily,
    fontSize,
    letterSpacing,
  },
  measure: { opacity: 0 },
});
