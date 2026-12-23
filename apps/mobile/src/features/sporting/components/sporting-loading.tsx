import { StyleSheet, View } from "react-native";
import { LoadingGroup } from "@/shared/components/loading-group";
import { Skeleton } from "@/shared/components/skeleton";
import { EntryGroup } from "@/shared/components/entry-group";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { tokens } from "@/shared/theme/tokens";
import { ContactLinkSkeleton } from "./contact-link";
import { StandingsSkeleton } from "./standings-loading";
import { CalendarSkeleton } from "./calendar-loading";

function IdentitySkeleton({ club }: Readonly<{ club?: boolean }>) {
  const size = tokens.size.media.sportingIdentity;
  return (
    <View style={styles.identity}>
      <Skeleton width={size} height={size} radius={tokens.radius.full} />
      {!club && <Skeleton width="30%" height={tokens.size.icon.lg} />}
      <TextSkeleton role="headingLarge" width="70%" />
      <Skeleton width={club ? "30%" : "55%"} height={tokens.size.icon.lg} />
      {!club && (
        <Skeleton
          width="50%"
          height={tokens.size.control.compact}
          radius={tokens.radius.full}
        />
      )}
    </View>
  );
}

/** One initial announcement combines the team's identity with its first applicable content. */
export function SportingTeamLoading({
  calendar = false,
}: Readonly<{ calendar?: boolean }>) {
  return (
    <LoadingGroup label="Chargement de l’équipe" style={styles.body}>
      <IdentitySkeleton />
      {calendar ? <CalendarSkeleton /> : <StandingsSkeleton />}
    </LoadingGroup>
  );
}

/** A pool opens its standings tab; identity and the row block share one read announcement. */
export function SportingPoolLoading() {
  return (
    <LoadingGroup label="Chargement de la poule" style={styles.body}>
      <IdentitySkeleton />
      <StandingsSkeleton />
    </LoadingGroup>
  );
}

/** A club's initial information tab retains its identity and basic information rows. */
export function SportingClubLoading() {
  return (
    <LoadingGroup label="Chargement du club" style={styles.body}>
      <IdentitySkeleton club />
      <ClubInformationSkeleton />
    </LoadingGroup>
  );
}

export function ClubInformationSkeleton() {
  return (
    <View style={styles.information}>
      <TextSkeleton role="navigation" width="40%" />
      <EntryGroup raised>
        <ContactLinkSkeleton />
        <ContactLinkSkeleton />
        <ContactLinkSkeleton />
      </EntryGroup>
    </View>
  );
}

const styles = StyleSheet.create({
  body: { gap: tokens.spacing.lg },
  identity: { alignItems: "center", gap: tokens.spacing.sm },
  information: { gap: tokens.spacing.md },
});
