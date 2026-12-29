import { useRouter } from "expo-router";
import { useSportingNavigation } from "../navigation";
import { CalendarDays, FileText } from "lucide-react-native";
import { StyleSheet, Text, View } from "react-native";
import type {
  MatchDetailResponse,
  MatchDocumentKindEnum,
} from "../../../../.generated/schemas/index.zod";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { formatSportingSchedule } from "../model/sporting-time";
import { ContactLink, InformationRow, mapDestination } from "./contact-link";
import { safeWebsite } from "@/shared/native/safe-website";
import { matchDocumentLabels } from "../api/match-document";
import { MatchSurface } from "./match-surface";

/** Independent current match facts and explicitly offered document actions. */
export interface MatchInformationProps {
  detail: MatchDetailResponse;
  displayTimeZone?: string;
}

/** Approved information order: division, schedule, referees, pool, venue and qualified source. */
export function MatchInformation({
  detail,
  displayTimeZone,
}: Readonly<MatchInformationProps>) {
  const router = useRouter();
  const sporting = useSportingNavigation();
  const { colors } = useTheme();
  const match = detail.match;
  const division = match.pool.classification.division;
  const information = detail.documents.some(
    (document) => document.kind === "information",
  );
  const schedule = formatSportingSchedule(match.schedule, displayTimeZone);
  const venue = [detail.venueName, detail.venueAddress]
    .filter(Boolean)
    .join(" - ");

  function openDocument(kind: MatchDocumentKindEnum) {
    router.push({
      pathname: "/match-document",
      params: { matchId: match.id, kind },
    });
  }

  return (
    <MatchSurface revealBlock="information">
      <View style={styles.heading}>
        <Text
          accessibilityRole="header"
          style={[tokens.typography.heading, { color: colors.text }]}
        >
          Informations
        </Text>
      </View>
      <InformationRow
        label="Division"
        value={division?.name ?? "-"}
        separated={false}
      />
      <InformationRow
        label="Date et heure"
        value={`${schedule.date}${match.schedule.instant ? " à " : "\n"}${schedule.time}`}
      />
      <InformationRow
        label="Arbitres"
        value={detail.referees?.length ? detail.referees.join("\n") : "-"}
      />
      <InformationRow
        label="Poule"
        value={match.pool.pool.name}
        supporting={
          [match.pool.competitionName, match.pool.phaseName]
            .filter(Boolean)
            .join(" - ") || undefined
        }
        onPress={() => sporting.navigate("pool", match.pool.pool.id)}
      />
      {information ? (
        <InformationRow
          label="Lieu"
          value={venue || matchDocumentLabels.information}
          accessibilityHint={venue ? "Ouvre la fiche d’information" : undefined}
          icon={FileText}
          onPress={() => openDocument("information")}
        />
      ) : (
        <ContactLink
          presentation="information"
          label="Lieu"
          value={venue || undefined}
          destination={
            detail.venueAddress
              ? mapDestination(detail.venueAddress)
              : undefined
          }
        />
      )}
      {detail.officialCalendarUrl && (
        <ContactLink
          presentation="information"
          label="Source"
          value="Calendrier officiel"
          destination={safeWebsite(detail.officialCalendarUrl)}
          icon={CalendarDays}
        />
      )}
      {detail.documents
        .filter((document) => document.kind !== "information")
        .map((document) => (
          <InformationRow
            key={document.kind}
            label="Document"
            value={matchDocumentLabels[document.kind]}
            icon={FileText}
            onPress={() => openDocument(document.kind)}
          />
        ))}
    </MatchSurface>
  );
}

const styles = StyleSheet.create({
  heading: {
    paddingHorizontal: tokens.layout.surface.inset,
    paddingTop: tokens.layout.surface.inset,
    paddingBottom: tokens.spacing.sm,
  },
});
