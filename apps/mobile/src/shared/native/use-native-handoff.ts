import { useActionFeedback } from "@/shared/components/action-feedback";
import { useRef, useState } from "react";
import { Linking } from "react-native";

/**
 * Opens a caller-qualified destination with ordinary pending UI and safe failure feedback.
 * A route that remains mounted after losing focus can supply a live validity check.
 * A successful handoff proves neither installation nor completion in the destination application.
 */
export function useNativeHandoff(
  destination?: string | { open(): Promise<void>; errorMessage?: string },
  isCurrent?: () => boolean,
  onAccepted?: () => void,
) {
  const feedback = useActionFeedback();
  const opening = useRef(false);
  const [status, setStatus] = useState<"idle" | "pending" | "failed">("idle");

  /** Dispatches one explicit native opening; failures permit only a later explicit attempt. */
  async function open() {
    if (!destination || opening.current || isCurrent?.() === false) {
      return;
    }
    opening.current = true;
    feedback.clear();
    setStatus("pending");
    let failed = false;
    try {
      onAccepted?.();
      if (typeof destination === "string") {
        await Linking.openURL(destination);
      } else {
        await destination.open();
      }
    } catch {
      if (isCurrent?.() !== false) {
        failed = true;
        feedback.error(
          typeof destination === "string"
            ? undefined
            : destination.errorMessage,
        );
      }
    } finally {
      opening.current = false;
      setStatus(failed ? "failed" : "idle");
    }
  }

  return { open, pending: status === "pending", failed: status === "failed" };
}
