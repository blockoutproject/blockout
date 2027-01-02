import { hashKey, useQuery } from "@tanstack/react-query";
import { useCallback, useState, type ReactNode } from "react";
import type { SportingSeasonResponse } from "../../../../.generated/schemas/index.zod";
import { PageHeader } from "@/shared/components/page-header";
import { useConsultationQueries } from "../api/use-consultation-queries";
import {
  PoolMap,
  PoolMapLoading,
  usePoolMapParticipants,
} from "../components/pool-map";
import { PoolStandings, StandingsContent } from "../components/pool-standings";
import { calendarScenes, calendarTabs } from "../components/sporting-calendar";
import {
  SportingInitialComposition,
  type SportingInitialRead,
} from "../components/sporting-initial-composition";
import { SportingTabsLoading } from "../components/sporting-loading";
import { SportingTabs } from "../components/sporting-tabs";
import { poolSubtitle } from "../model/resource-sections";

/** Route-owned F06 composition receives the current season. */
export interface PoolScreenProps {
  poolId: string;
  /** The single F06 reader is shared with its control, without coupling public count to admission. */
  initialFollow?: SportingInitialRead;
  renderFollow?: (season: SportingSeasonResponse) => ReactNode;
}

/** Opens one exact pool/phase without an entitlement dependency. */
export function PoolScreen(props: Readonly<PoolScreenProps>) {
  const queries = useConsultationQueries();
  return (
    <PoolPage key={hashKey(queries.pool(props.poolId).queryKey)} {...props} />
  );
}

/** Admits the first useful pool composition, then retains its identity while later scenes recover independently. */
function PoolPage({
  poolId,
  initialFollow,
  renderFollow,
}: Readonly<PoolScreenProps>) {
  const queries = useConsultationQueries();
  const pool = useQuery(queries.pool(poolId));
  const [{ tab, mapVisited }, setVisit] = useState({
    tab: "standings",
    mapVisited: false,
  });
  const selectTab = useCallback((id: string) => {
    setVisit((visit) => ({
      tab: id,
      mapVisited: visit.mapVisited || id === "map",
    }));
  }, []);
  const data = pool.data;
  // Retain the participant observer after the Map's first settled visit.
  const participantRead = usePoolMapParticipants(
    data?.pool.pool.id ?? poolId,
    data !== undefined && mapVisited,
  );
  return (
    <SportingInitialComposition
      initialSceneSelected={tab === "standings"}
      detail={pool}
      follow={initialFollow}
      header={<PageHeader title="La poule" />}
      loading={
        <SportingTabsLoading
          label="Chargement de la poule"
          calendar={calendarTabs.some(({ id }) => id === tab)}
        />
      }
    >
      {data && (
        <SportingTabs
          selected={tab}
          onSelect={selectTab}
          identity={data.pool.pool}
          kind="pool"
          classification={data.pool.classification}
          season={data.pool.season}
          subtitle={poolSubtitle(data.pool)}
          follow={renderFollow?.(data.pool.season)}
          tabs={[
            {
              id: "standings",
              label: "Classement",
              content: (
                <PoolStandings
                  poolId={data.pool.pool.id}
                  active={tab === "standings"}
                />
              ),
              preview: <StandingsContent />,
            },
            ...calendarScenes({ poolId }, tab),
            {
              id: "map",
              label: "Carte",
              content: (
                <PoolMap
                  pool={data.pool}
                  active={tab === "map"}
                  participantRead={participantRead}
                />
              ),
              preview: <PoolMapLoading />,
              fullHeight: true,
              swipeDisabled: participantRead.interactive,
            },
          ]}
        />
      )}
    </SportingInitialComposition>
  );
}
