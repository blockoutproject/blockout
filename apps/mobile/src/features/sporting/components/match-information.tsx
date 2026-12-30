import { useRouter } from "expo-router";
import {
  CalendarDays,
  ChevronRight,
  FileText,
  Globe,
  MapPin,
  Users,
  ArrowUpRight,
} from "lucide-react-native";
import { StyleSheet, Text, View } from "react-native";
import type { MatchDetailResponse } from "../../../../.generated/schemas/index.zod";
import { EntrySection } from "@/shared/components/entry-group";
import { EntryRow, entryRowLayout } from "@/shared/components/entry-row";
import { RevealSection } from "@/shared/components/section-content-reveal";
import { safeWebsite } from "@/shared/native/safe-website";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import {
  availableMatchDocuments,
  matchDocumentLabels,
} from "../api/match-document";
import { poolSubtitle } from "../model/resource-sections";
import { SportingLink } from "../link";
import { formatSportingSchedule } from "../model/sporting-time";
import { ContactLink, mapDestination } from "./contact-link";
import { DivisionBadge } from "./match-summary";
import { SportingCrest } from "./sporting-identity";

/** The venue, calendar and eligible documents are independent destinations. */
export function MatchInformation({
  detail,
  displayTimeZone,
}: Readonly<{ detail: MatchDetailResponse; displayTimeZone?: string }>) {
  const router = useRouter();
  const { colors } = useTheme();
  const { match, venueAddress, venueName, referees } = detail;
  const { date, time } = formatSportingSchedule(
    match.schedule,
    displayTimeZone,
  );
  const venue = [venueName, venueAddress].filter(Boolean).join(" - ");
  const { pool, classification } = match.pool;
  const { division } = classification;
  const competition = poolSubtitle(match.pool);
  const calendar = safeWebsite(detail.officialCalendarUrl);
  const documents = availableMatchDocuments(detail);
  return (
    <>
      <RevealSection sectionKey="information" style={styles.section}>
        <EntrySection title="Informations">
          <ContactLink
            label="Date et heure"
            value={`${date}${match.schedule.instant ? " à " : "\n"}${time}`}
            icon={CalendarDays}
          />
          <ContactLink
            label="Lieu"
            value={venue || "-"}
            icon={MapPin}
            destination={
              venueAddress ? mapDestination(venueAddress) : undefined
            }
            external
          />
          <SportingLink
            kind="pool"
            id={pool.id}
            label={`Poule : ${[pool.name, division?.name, competition].filter(Boolean).join(" - ")}`}
            style={entryRowLayout.row}
          >
            <SportingCrest
              kind="pool"
              identity={pool}
              division={division}
              size={tokens.size.control.compact}
              themedFallback
            />
            <View style={styles.pool}>
              <Text style={[styles.name, { color: colors.text }]}>
                {pool.name}
              </Text>
              {division && <DivisionBadge division={division} />}
              {!!competition && (
                <Text
                  style={[
                    tokens.typography.metadata,
                    { color: colors.secondaryText },
                  ]}
                >
                  {competition}
                </Text>
              )}
            </View>
            <ChevronRight
              accessible={false}
              color={colors.icon}
              size={tokens.size.icon.sm}
            />
          </SportingLink>
          <ContactLink
            label="Arbitres"
            value={referees?.length ? referees.join(", ") : "Non renseignés"}
            icon={Users}
          />
        </EntrySection>
      </RevealSection>
      {(calendar || documents.length > 0) && (
        <RevealSection sectionKey="documents" style={styles.section}>
          <EntrySection title="Documents et liens">
            {calendar && (
              <ContactLink
                label="Calendrier officiel"
                destination={calendar}
                icon={Globe}
                external
              />
            )}
            {documents.map(({ kind }) => (
              <EntryRow
                key={kind}
                label={matchDocumentLabels[kind]}
                accessibilityRole="link"
                icon={FileText}
                trailing={
                  <ArrowUpRight
                    size={tokens.size.icon.sm}
                    color={colors.secondaryText}
                  />
                }
                onPress={() =>
                  router.push({
                    pathname: "/match-document",
                    params: { matchId: match.id, kind },
                  })
                }
              />
            ))}
          </EntrySection>
        </RevealSection>
      )}
    </>
  );
}

const styles = StyleSheet.create({
  section: {
    paddingHorizontal: tokens.spacing.screen,
    paddingTop: tokens.layout.section.gap,
  },
  pool: { flex: 1, gap: tokens.spacing.xs },
  name: {
    ...tokens.typography.row,
    fontFamily: tokens.typography.strong.fontFamily,
  },
});
