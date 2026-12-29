import {
  createContext,
  useCallback,
  useContext,
  useState,
  type PropsWithChildren,
} from "react";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { hashKey } from "@tanstack/react-query";
import type { SearchResourceTypeEnum } from "../../../../.generated/schemas/index.zod";
import { useSearchOptions } from "../api/use-search-options";
import {
  reconcileSearchFilters,
  searchFiltersSchema,
  type SearchFilters,
} from "../model/search-filters";

/** Remembers accepted criteria, with undefined reserved for a new visit's uninitialized selection. */
function useSportingSelection(
  resource: SearchResourceTypeEnum,
  enabled: boolean,
) {
  const query = useSearchOptions(resource, enabled);
  const [selection, setSelection] = useState<{
    filters: SearchFilters;
    initialKey: string;
  }>();
  const filters = selection?.filters;

  function apply(next: SearchFilters) {
    setSelection((current) => ({
      filters: next,
      initialKey: current?.initialKey ?? hashKey([next]),
    }));
  }

  // Wait for this visit's successful read and drop obsolete choices before the list can request them.
  if (
    enabled &&
    query.isSuccess &&
    query.isFetchedAfterMount &&
    query.fetchStatus === "idle"
  ) {
    const next = reconcileSearchFilters(filters, query.data);
    if (next !== filters) {
      apply(next);
    }
  }
  const reset = useCallback(() => setSelection(undefined), []);
  const key = hashKey([filters]);
  // Resolving this visit's first filters continues the existing initial list.
  const listFilterKey =
    selection && key !== selection.initialKey ? key : undefined;
  return { query, filters, listFilterKey, apply, reset };
}

/** One visit spans the native search, draft and selection routes; no callback registry or persisted history. */
function useVisit(enter: boolean) {
  const [active, setActive] = useState(enter);
  if (enter && !active) {
    setActive(true);
  }
  const team = useSportingSelection("team", active);
  const pool = useSportingSelection("pool", active);
  const [editing, setEditing] = useState<SearchResourceTypeEnum>("team");
  const draft = useForm<SearchFilters>({
    defaultValues: {},
    resolver: zodResolver(searchFiltersSchema),
  });
  const resetTeam = team.reset;
  const resetPool = pool.reset;
  const resetDraft = draft.reset;
  const resetVisit = useCallback(() => {
    setActive(false);
    resetTeam();
    resetPool();
    setEditing("team");
    resetDraft({});
  }, [resetTeam, resetPool, resetDraft]);
  return { team, pool, editing, setEditing, draft, resetVisit };
}

const SearchVisitContext = createContext<
  ReturnType<typeof useVisit> | undefined
>(undefined);

/** Starts reads on Search entry and retains the visit while its mounted page is covered by another route. */
export function SearchVisitProvider({
  children,
  enter = true,
}: Readonly<PropsWithChildren<{ enter?: boolean }>>) {
  const visit = useVisit(enter);
  return <SearchVisitContext value={visit}>{children}</SearchVisitContext>;
}

/** Reads the single retained search visit shared by its list, criteria and native choice routes. */
export function useSearchVisit() {
  const visit = useContext(SearchVisitContext);
  if (!visit) {
    throw new Error("Search visit provider is required");
  }
  return visit;
}
