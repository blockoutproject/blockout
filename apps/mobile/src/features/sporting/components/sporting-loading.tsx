import { StyleSheet, useWindowDimensions, View } from "react-native";
import { ButtonSkeleton } from "@/shared/components/button-skeleton";
import { LoadingGroup } from "@/shared/components/loading-group";
import { LogoSkeleton, Skeleton } from "@/shared/components/skeleton";
import { EntryRowSkeleton } from "@/shared/components/list-loading";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { tokens } from "@/shared/theme/tokens";
import { StandingsSkeleton } from "./standings-loading";
import { CalendarSkeleton } from "./calendar-loading";

/** Keep the selected calendar when an identity or Follow read becomes pending again. */
export function SportingTabsLoading({
  label,
  calendar,
}: Readonly<{ label: string; calendar: boolean }>) {
  return (
    <LoadingGroup
      label={label}
      style={calendar ? styles.calendar : styles.body}
    >
      <IdentitySkeleton />
      {calendar ? <CalendarSkeleton /> : <StandingsSkeleton />}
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
      <TextSkeleton role="section" width="40%" />
      <View>
        <EntryRowSkeleton />
        <EntryRowSkeleton />
        <EntryRowSkeleton />
      </View>
    </View>
  );
}

function IdentitySkeleton({ club = false }: Readonly<{ club?: boolean }>) {
  const { logo, pendingBadgeHeight } = tokens.sporting.identity;
  const { fontScale } = useWindowDimensions();
  const badge = {
    height: pendingBadgeHeight * fontScale,
    radius: tokens.radius.badge,
  };
  return (
    <View style={styles.body}>
      <View style={styles.identity}>
        <LogoSkeleton size={logo} />
        <TextSkeleton role="sportingTitle" width="62%" />
        <Skeleton width={club ? "37%" : "32%"} {...badge} />
        {!club && (
          <>
            <View style={styles.row}>
              {(["20%", "13%", "24%"] as const).map((width) => (
                <Skeleton key={width} width={width} {...badge} />
              ))}
            </View>
            <View style={styles.follow}>
              <ButtonSkeleton size="compact" />
            </View>
          </>
        )}
      </View>
      <View style={styles.row}>
        {[0, 1, 2, 3].map((key) => (
          <View key={key} style={styles.tab}>
            <Skeleton height={tokens.layout.selection.tabIndicatorHeight} />
          </View>
        ))}
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  identity: { alignItems: "center", gap: tokens.spacing.sm },
  row: {
    flexDirection: "row",
    justifyContent: "center",
    gap: tokens.spacing.sm,
    width: "100%",
  },
  tab: { flex: 1, paddingVertical: tokens.layout.selection.tabVerticalInset },
  follow: { width: "46%" },
  body: { gap: tokens.spacing.lg },
  calendar: { gap: tokens.layout.content.start },
  information: { gap: tokens.layout.section.titleGap },
});
