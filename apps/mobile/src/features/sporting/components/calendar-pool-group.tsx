import { ChevronRight } from "lucide-react-native";
import { Text, View } from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { SportingLink } from "../link";
import { CalendarMatch, type CalendarMatchProps } from "./calendar-match";
import { calendarStyles as styles } from "./calendar-styles";
import { SportingBadges, sportingDetails } from "./sporting-badges";
import { SportingCrest } from "./sporting-identity";

interface CalendarPoolGroupProps extends CalendarMatchProps {
  first: boolean;
  last: boolean;
  currentPoolId?: string;
}

/** Each recycled encounter paints its own part of one continuous pool surface. */
export function CalendarPoolGroup({
  first,
  last,
  currentPoolId,
  ...props
}: Readonly<CalendarPoolGroupProps>) {
  const { colors } = useTheme();
  const { pool } = props.match;
  const { backgroundImage, ...surface } = colors.card.calendar(
    pool.classification.division?.color,
  );
  return (
    <View
      style={[
        styles.groupPart,
        surface,
        first ? styles.groupStart : styles.nextMatch,
        last && styles.groupEnd,
      ]}
    >
      {first && (
        <PoolHeading
          pool={pool}
          active={props.active}
          linked={pool.pool.id.toLowerCase() !== currentPoolId?.toLowerCase()}
          backgroundImage={backgroundImage}
        />
      )}
      <CalendarMatch {...props} />
    </View>
  );
}

function PoolHeading({
  pool: { pool: identity, classification },
  active,
  linked,
  backgroundImage,
}: Readonly<{
  pool: CalendarMatchProps["match"]["pool"];
  active: boolean;
  linked: boolean;
  backgroundImage?: string;
}>) {
  const { colors } = useTheme();
  const { division, details, label } = sportingDetails({
    identity,
    classification,
  });
  const style = [styles.poolHeading, { backgroundImage }];
  const content = (
    <>
      <SportingCrest
        identity={identity}
        kind="pool"
        division={division}
        size={tokens.sporting.calendar.poolLogo}
        themedFallback
      />
      <View style={styles.poolCopy}>
        <Text
          accessibilityRole="header"
          style={[styles.poolName, { color: colors.text }]}
        >
          {identity.name}
        </Text>
        <SportingBadges details={details} tinted />
      </View>
    </>
  );
  if (!linked) {
    return <View style={style}>{content}</View>;
  }
  return (
    <SportingLink
      kind="pool"
      id={identity.id}
      label={label}
      active={active}
      style={style}
    >
      {content}
      <ChevronRight
        accessible={false}
        size={tokens.size.icon.entry}
        color={colors.text}
        strokeWidth={2.5}
      />
    </SportingLink>
  );
}
