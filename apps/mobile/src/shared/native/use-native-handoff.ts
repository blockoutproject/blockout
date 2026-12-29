import { useActionFeedback } from "@/shared/components/action-feedback";
import { NavigationContext } from "expo-router/react-navigation";
import { use, useEffect, useRef, useState } from "react";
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
  const [pending, setPending] = useState(false);
  const [failed, setFailed] = useState(false);
  const navigation = use(NavigationContext);
  useEffect(() => {
    if (failed) {
      return navigation?.addListener("blur", () => setFailed(false));
    }
  }, [navigation, failed]);

  /** Dispatches one explicit native opening; failures permit only a later explicit attempt. */
  async function open() {
    if (!destination || opening.current || isCurrent?.() === false) {
      return;
    }
    opening.current = true;
    feedback.clear();
    setFailed(false);
    setPending(true);
    try {
      onAccepted?.();
      if (typeof destination === "string") {
        await Linking.openURL(destination);
      } else {
        await destination.open();
      }
    } catch {
      if (isCurrent?.() !== false) {
        setFailed(true);
        feedback.error(
          typeof destination === "string"
            ? undefined
            : destination.errorMessage,
        );
      }
    } finally {
      opening.current = false;
      setPending(false);
    }
  }

  return { open, pending, failed };
}
