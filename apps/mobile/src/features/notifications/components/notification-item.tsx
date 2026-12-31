import { Pressable, StyleSheet, Text, View } from "react-native";
import { Radio, TvMinimalPlay } from "lucide-react-native";
import type { NotificationResponse } from "../../../../.generated/schemas/index.zod";
import { actionState } from "@/shared/components/action";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { divisionTextColor } from "@/features/sporting/presentation";
import {
  SportingLogo,
  ScorePair,
  currentSportingTimeZone,
  dayInZone,
  formatSportingDay,
  formatSportingTime,
  matchScoreLabel,
  scoreBadgeStyle,
} from "@/features/sporting/notification-presentation";
import {
  NotificationRow,
  notificationLogoSize,
} from "./notification-card-layout";

/** Adjacent retained entries can belong to the same period across a page boundary. */
export interface NotificationItemProps {
  notification: NotificationResponse;
  previousCreatedAt?: string;
  onPress: () => void;
  pending?: boolean;
}

/** Compare civil dates, not the length of local days. Only today's age uses elapsed time. */
function receipt(createdAt: string, previous?: string) {
  const timeZone = currentSportingTimeZone();
  const now = new Date();
  const received = new Date(createdAt);
  const today = Date.parse(dayInZone(now, timeZone));
  const day = dayInZone(received, timeZone);

  function period(date: string) {
    const days = (today - Date.parse(date)) / 86_400_000;
    if (days <= 0) {
      return "Aujourd’hui";
    }
    if (days === 1) {
      return "Hier";
    }
    return days < 7 ? "7 derniers jours" : "Plus tôt";
  }

  const group = period(day);
  let label;
  if (group === "Aujourd’hui") {
    const minutes = Math.floor((now.getTime() - received.getTime()) / 60_000);
    label =
      minutes < 1
        ? "À l’instant"
        : minutes < 60
          ? `${minutes} min`
          : `${Math.floor(minutes / 60)} h`;
  } else if (group !== "Hier") {
    label = new Intl.DateTimeFormat("fr-FR", {
      timeZone,
      day: "numeric",
      month: "short",
    }).format(received);
  }
  return {
    heading:
      previous && period(dayInZone(new Date(previous), timeZone)) === group
        ? undefined
        : group,
    label,
    full: `${formatSportingDay(day)} à ${formatSportingTime(createdAt, timeZone)}`,
  };
}

/** A retained video family alone does not establish a current link. The title may contain just the official notation. */
function videoLabel({ family, title, match }: NotificationResponse) {
  if (
    !title ||
    title === match.result?.specialLabel?.trim() ||
    family === "result"
  ) {
    return;
  }
  if (family === "live-link") {
    return match.result?.state === "final" ? undefined : "Direct";
  }
  return "Replay";
}

export function NotificationItem({
  notification: row,
  previousCreatedAt,
  onPress,
  pending = false,
}: Readonly<NotificationItemProps>) {
  const { colors } = useTheme();
  const { match, division } = row;
  const { heading, label, full } = receipt(row.createdAt, previousCreatedAt);
  const result = match.result?.state === "final" ? match.result : undefined;
  const score =
    result?.homeSets !== undefined && result.awaySets !== undefined
      ? matchScoreLabel(result)
      : undefined;
  const video = videoLabel(row);
  const VideoIcon = video === "Direct" ? Radio : TvMinimalPlay;
  const home = match.home.name.trim() || "Nom indisponible";
  const away = match.away.name.trim() || "Nom indisponible";
  const summary = [`${home} - ${away}`, score, result?.specialLabel, video]
    .filter(Boolean)
    .join(", ");
  const teamStyle = [
    tokens.typography.notificationTeam,
    !row.read && styles.unread,
    { color: colors.text },
  ];

  const detailStyle = [styles.detail, { color: colors.text }];
  const details =
    score || result?.specialLabel || video ? (
      <>
        {score && (
          <View
            style={[
              scoreBadgeStyle,
              {
                backgroundColor: division.color,
                boxShadow: colors.scoreShadow,
              },
            ]}
          >
            <ScorePair
              home={result?.homeSets}
              away={result?.awaySets}
              color={divisionTextColor(division.color)}
            />
          </View>
        )}
        {!!result?.specialLabel && (
          <Text style={detailStyle}>{result.specialLabel}</Text>
        )}
        {video && (
          <View style={styles.video}>
            <VideoIcon
              accessible={false}
              color={colors.text}
              size={tokens.size.icon.sm}
            />
            <Text style={detailStyle}>{video}</Text>
          </View>
        )}
      </>
    ) : null;

  function teamLogo(team: typeof match.home) {
    return (
      <SportingLogo kind="team" identity={team} size={notificationLogoSize} />
    );
  }

  return (
    <>
      {heading && (
        <Text
          accessibilityRole="header"
          style={[
            styles.heading,
            previousCreatedAt && styles.nextPeriod,
            { color: colors.text },
          ]}
        >
          {heading}
        </Text>
      )}
      <Pressable
        accessibilityRole="link"
        accessibilityLabel={`${summary}. ${full} - ${row.read ? "lue" : "non lue"}`}
        accessibilityHint="Ouvrir la fiche du match"
        {...actionState(false, pending)}
        onPress={onPress}
      >
        <NotificationRow
          homeLogo={teamLogo(match.home)}
          awayLogo={teamLogo(match.away)}
          details={details}
        >
          <Text style={teamStyle}>{home}</Text>
          <Text style={teamStyle}>{away}</Text>
          {label && (
            <Text style={[styles.received, { color: colors.secondaryText }]}>
              {label}
            </Text>
          )}
        </NotificationRow>
      </Pressable>
    </>
  );
}

const styles = StyleSheet.create({
  heading: { ...tokens.typography.section, marginBottom: tokens.spacing.tight },
  nextPeriod: { marginTop: tokens.spacing.lg },
  unread: { fontFamily: tokens.typography.navigation.fontFamily },
  received: {
    ...tokens.typography.notificationAge,
    marginTop: tokens.spacing.optical,
  },
  detail: { ...tokens.typography.calendarTeam, letterSpacing: 0 },
  video: { flexDirection: "row", alignItems: "center", gap: tokens.spacing.xs },
});
