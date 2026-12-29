import { useQuery } from "@tanstack/react-query";
import { useRouter } from "expo-router";
import { createContext, useContext, useEffect, useState } from "react";
import type { PropsWithChildren } from "react";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { SelectionList } from "@/shared/components/selection-list";
import { Sheet, SheetContent } from "@/shared/components/sheet";
import { EmptyState, ErrorState } from "@/shared/components/state-card";
import { useConsultationQueries } from "../api/use-consultation-queries";

export const noClubSeasonTitle = "Pas de saison à afficher";

export const clubSeasonTitle = "Saison du club";

type ClubSeasonSelection = Readonly<{
  clubId: string;
  seasonId: string;
  onSelect: (id: string) => void;
}>;

const ClubSeasonContext = createContext<{
  request: ClubSeasonSelection | undefined;
  setRequest: (request: ClubSeasonSelection | undefined) => void;
} | null>(null);

/** Keeps the sheet's one open request above the tabs while the Club screen owns the accepted selection. */
export function ClubSeasonProvider({ children }: Readonly<PropsWithChildren>) {
  const [request, setRequest] = useState<ClubSeasonSelection>();
  return (
    <ClubSeasonContext value={{ request, setRequest }}>
      {children}
    </ClubSeasonContext>
  );
}

export function useClubSeasonSelection() {
  return useContext(ClubSeasonContext);
}

export function ClubSeasonSheet() {
  const router = useRouter();
  const { request, setRequest } = useClubSeasonSelection() ?? {};
  useEffect(() => () => setRequest?.(undefined), [setRequest]);

  return (
    <Sheet title={clubSeasonTitle} onClose={() => router.back()}>
      <SheetContent>
        {request ? (
          <ClubSeasonChoices
            selection={request}
            onClose={() => router.back()}
          />
        ) : (
          <ErrorState />
        )}
      </SheetContent>
    </Sheet>
  );
}

function ClubSeasonChoices({
  selection,
  onClose,
}: Readonly<{ selection: ClubSeasonSelection; onClose: () => void }>) {
  const queries = useConsultationQueries();
  // The originating screen already reads the options. Observe the same cache without fetching again on open.
  const club = useQuery({ ...queries.club(selection.clubId), enabled: false });
  if (hasReadError(club)) {
    return (
      <ReadFeedback
        query={club}
        loadingContent={null}
        onRetry={() => club.refetch({ cancelRefetch: false })}
      />
    );
  }
  const seasons = club.data?.seasons ?? [];
  const selected =
    seasons.find(({ id }) => id === selection.seasonId) ?? seasons[0];
  if (!selected) {
    return <EmptyState title={noClubSeasonTitle} />;
  }
  return (
    <SelectionList
      variant="open"
      options={seasons.map(({ id, label }) => ({ value: id, label }))}
      selected={selected.id}
      onSelect={(id) => {
        selection.onSelect(id);
        onClose();
      }}
    />
  );
}
