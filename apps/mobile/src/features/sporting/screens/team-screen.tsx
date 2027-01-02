import { hashKey, useQuery } from "@tanstack/react-query";
import { useState, type ReactNode } from "react";
import type { SportingSeasonResponse } from "../../../../.generated/schemas/index.zod";
import { PageHeader } from "@/shared/components/page-header";
import { Skeleton } from "@/shared/components/skeleton";
import { tokens } from "@/shared/theme/tokens";
import { useConsultationQueries } from "../api/use-consultation-queries";
import { PoolParticipationLink } from "../components/pool-participation-link";
import { PoolStandings, StandingsContent } from "../components/pool-standings";
import { calendarScenes, calendarTabs } from "../components/sporting-calendar";
import {
  SportingInitialComposition,
  type SportingInitialRead,
} from "../components/sporting-initial-composition";
import { SportingTabsLoading } from "../components/sporting-loading";
import { SportingTabs } from "../components/sporting-tabs";
import { poolLabel } from "../model/resource-sections";

/** Route-owned F06 composition receives the current season. */
export interface TeamScreenProps {
  teamId: string;
  /** F06 supplies its same usable-holder read to this first composition and the single control. */
  initialFollow?: SportingInitialRead;
  renderFollow?: (season: SportingSeasonResponse) => ReactNode;
}

/** Public team page retains clubless professional teams and exact participation identities. */
export function TeamScreen(props: Readonly<TeamScreenProps>) {
  const queries = useConsultationQueries();
  return (
    <TeamPage key={hashKey(queries.team(props.teamId).queryKey)} {...props} />
  );
}

/** One follow region and aggregate calendars remain attached to the team while phase tabs change. */
function TeamPage({
  teamId,
  initialFollow,
  renderFollow,
}: Readonly<TeamScreenProps>) {
  const queries = useConsultationQueries();
  const team = useQuery(queries.team(teamId));
  const [selected, setSelected] = useState<string>(calendarTabs[0].id);
  const data = team.data;
  const divisionColor = data?.team.classification.division?.color;
  const participations = data?.participations ?? [];
  const poolSelected = participations.some(({ pool }) => pool.id === selected);
  const tab =
    poolSelected || calendarTabs.some(({ id }) => id === selected)
      ? selected
      : calendarTabs[0].id;

  const phaseScenes = participations.map((participation) => {
    const { id } = participation.pool;
    const active = tab === id;
    return {
      id,
      label: poolLabel(participation),
      content: (
        <PoolStandings
          poolId={id}
          divisionColor={divisionColor}
          highlightTeamId={teamId}
          active={active}
        >
          <PoolParticipationLink pool={participation} active={active} />
        </PoolStandings>
      ),
      preview: (
        <StandingsContent
          participation={
            <Skeleton height={tokens.touch.minimum} shape="rectangle" />
          }
        />
      ),
    };
  });

  return (
    <SportingInitialComposition
      initialSceneSelected={tab === calendarTabs[0].id}
      detail={team}
      follow={initialFollow}
      header={<PageHeader title="L’équipe" />}
      loading={
        <SportingTabsLoading
          label="Chargement de l’équipe"
          calendar={!poolSelected}
        />
      }
    >
      {data && (
        <SportingTabs
          selected={tab}
          onSelect={setSelected}
          identity={data.team.team}
          kind="team"
          classification={data.team.classification}
          season={data.team.season}
          clubId={data.team.club?.id}
          follow={renderFollow?.(data.team.season)}
          tabs={[...calendarScenes({ teamId }, tab), ...phaseScenes]}
        />
      )}
    </SportingInitialComposition>
  );
}
