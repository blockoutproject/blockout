import {
  useAccountSession,
  useOpenSignInInvitation,
} from "@/features/accounts/current-account";
import { useActionFeedback } from "@/shared/components/action-feedback";
import { usePro } from "./pro-provider";

/** Shares the guest invitation and signed-in paywall handoff across Pro entries. */
export function useOpenProEntry() {
  const { status } = useAccountSession();
  const openSignInInvitation = useOpenSignInInvitation();
  const { openPaywall } = usePro();
  const feedback = useActionFeedback();
  return () => {
    if (status === "guest") {
      openSignInInvitation();
      return;
    }
    feedback.clear();
    void openPaywall().catch(() => feedback.error());
  };
}
