import { useState, type PropsWithChildren } from "react";
import { useAuth0 } from "react-native-auth0";
import { useAccountAvailability } from "@/features/accounts/current-account";
import { SupportVisitProvider } from "../forms/support-visit";
import { supportContext, type SupportOrigin } from "../model/support-context";
import { supportDeviceContext } from "../api/support-device-context";

/** Existing F12 admission and optional in-memory origin; this composition grants no independent access. */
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
  const { accountId, status, subject } = session;
  const { user } = useAuth0();
  const [visit, setVisit] = useState(() => ({
    subject,
    accountId,
    key: 0,
    context: supportContext(origin),
  }));
  // A provisional draft can take its first UUID. Losing or replacing a known owner starts a fresh visit.
  if (
    visit.subject !== subject ||
    (visit.accountId !== null && visit.accountId !== accountId)
  ) {
    setVisit({ subject, accountId, key: visit.key + 1, context: {} });
  } else if (visit.accountId !== accountId) {
    setVisit({ ...visit, accountId });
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
    ...visit.context,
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
