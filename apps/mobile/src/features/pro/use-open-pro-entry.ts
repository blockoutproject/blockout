import {
  useAccountSession,
  useOpenSignInInvitation,
} from "@/features/accounts/current-account";
import { useNativeHandoff } from "@/shared/native/use-native-handoff";
import { usePro } from "./pro-provider";

/** Shares the guest invitation and signed-in paywall handoff across Pro entries. */
export function useOpenProEntry() {
  const { status } = useAccountSession();
  const openSignInInvitation = useOpenSignInInvitation();
  const { openPaywall } = usePro();
  const handoff = useNativeHandoff({ open: openPaywall });
  return status === "guest"
    ? { open: () => openSignInInvitation(), pending: false }
    : handoff;
}
