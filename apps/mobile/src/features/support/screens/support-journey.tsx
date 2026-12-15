import { useState, type PropsWithChildren } from "react";
import { useAuth0 } from "react-native-auth0";
import { useAccountAvailability } from "@/features/accounts/current-account";
import { SupportVisitProvider } from "../forms/support-visit";
import { supportContext, type SupportOrigin } from "../model/support-context";
import { supportDeviceContext } from "../api/support-device-context";

/** Existing F12 admission and untrusted route origin; this composition grants no independent access. */
export interface SupportJourneyProps extends PropsWithChildren {
  admitted: boolean;
  origin: SupportOrigin;
}

/** Reads already-known contact passively and keeps each draft within its current F05 owner. */
export function SupportJourney({
  admitted,
  origin,
  children,
}: Readonly<SupportJourneyProps>) {
  const { session, account, usable } = useAccountAvailability();
  const { accountId, status } = session;
  const { user } = useAuth0();
  const [navigation] = useState(() => supportContext(origin));
  const [visit, setVisit] = useState({ accountId, key: 0 });
  // A provisional draft can take its first UUID. Losing or replacing a known owner starts a fresh visit.
  if (visit.accountId !== accountId) {
    setVisit({
      accountId,
      key: visit.accountId === null ? visit.key : visit.key + 1,
    });
  }
  if (!admitted) {
    return null;
  }
  const knownAccount = usable ? account.data : undefined;
  const replyEmail =
    status === "authenticated"
      ? (knownAccount?.email ?? user?.email ?? "")
      : "";
  const context = {
    ...supportDeviceContext(),
    ...navigation,
    ...(accountId ? { accountId } : {}),
  };
  return (
    <SupportVisitProvider
      key={visit.key}
      context={context}
      replyEmail={replyEmail}
    >
      {children}
    </SupportVisitProvider>
  );
}
