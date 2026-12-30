import { StyleSheet, View } from "react-native";
import { LoadingGroup } from "@/shared/components/loading-group";
import { LogoSkeleton } from "@/shared/components/skeleton";
import { EntryRowSkeleton } from "@/shared/components/list-loading";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { tokens } from "@/shared/theme/tokens";
import { StandingsSkeleton } from "./standings-loading";
import { CalendarSkeleton } from "./calendar-loading";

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

      <EntryRowSkeleton />
      <EntryRowSkeleton />
      <EntryRowSkeleton />
    </View>
  );
}

function IdentitySkeleton({ club = false }: Readonly<{ club?: boolean }>) {
  return (
    <View style={styles.identity}>
      <LogoSkeleton size={tokens.sporting.identity.logo} />
      <TextSkeleton role="headingLarge" width="70%" />
      <TextSkeleton role="label" width="35%" />
      {!club && <TextSkeleton role="navigation" width="55%" />}
    </View>
  );
}

const styles = StyleSheet.create({
  identity: { alignItems: "center", gap: tokens.spacing.sm },
  body: { gap: tokens.spacing.lg },
  information: { gap: tokens.spacing.md },
});
