import {
  createContext,
  useCallback,
  useContext,
  useState,
  type PropsWithChildren,
} from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  getApplicationAccess,
  getGetApplicationAccessQueryKey,
} from "../../../../.generated/mobile";
import type { SessionSnapshot } from "@/features/accounts";

/** Explicit maintenance choice; the server checks the current principal's grant. */
export type MaintenanceBypass = SessionSnapshot;

const AccessContext = createContext<ReturnType<typeof useProcessAccess> | null>(
  null,
);

/** Reads the latest complete configuration through Query, independently of native identity restoration. */
function useProcessAccess() {
  const client = useQueryClient();
  const invalidate = useCallback(
    () =>
      client.invalidateQueries({ queryKey: getGetApplicationAccessQueryKey() }),
    [client],
  );
  const [bypass, setBypass] = useState<MaintenanceBypass>();
  // The public provider outlives each account. A late refusal can only clear its own choice.
  const clearBypass = useCallback(
    () => setBypass((current) => (current === bypass ? undefined : current)),
    [bypass],
  );
  const query = useQuery({
    queryKey: getGetApplicationAccessQueryKey(),
    queryFn: ({ signal }) => getApplicationAccess({ signal }),
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
  });
  return {
    bypass,
    clearBypass,
    invalidate,
    /** Records an eligible account session's local choice; true means recorded, never server authorization. */
    requestBypass(session: SessionSnapshot, eligible: boolean) {
      if (!eligible || !session.accountId) {
        return false;
      }
      setBypass({
        subject: session.subject,
        accountId: session.accountId,
      });
      return true;
    },
    snapshot: {
      maintenance: query.data?.maintenance,
      versions: query.data?.versions,
      complete: query.data,
      checking: query.isFetching,
      error: query.error,
    },
    checking: query.isFetching,
    query,
    retry: () => query.refetch(),
  };
}

/** Supplies current configuration and one ordinary React-owned maintenance choice. */
export function ApplicationAccessProvider({
  children,
}: Readonly<PropsWithChildren>) {
  const access = useProcessAccess();
  return <AccessContext value={access}>{children}</AccessContext>;
}

/** Returns the public access query and explicit maintenance choice. */
export function useApplicationAccess() {
  const access = useContext(AccessContext);
  if (!access) {
    throw new Error("Application access requires ApplicationAccessProvider");
  }
  return access;
}
