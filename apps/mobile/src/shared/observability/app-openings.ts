import { useEffect, useRef } from "react";
import { AppState } from "react-native";
import { recordApplicationOpening } from "../../../.generated/mobile";

/** Observes the launch and later foreground returns independently of navigation and identity. */
export function useAppOpenings() {
  const pendingOpening = useRef(true);

  useEffect(() => {
    function observe(state: typeof AppState.currentState) {
      if (state === "background") {
        pendingOpening.current = true;
      } else if (state === "active" && pendingOpening.current) {
        pendingOpening.current = false;
        void recordApplicationOpening().catch(() => undefined);
      }
    }

    const subscription = AppState.addEventListener("change", observe);
    observe(AppState.currentState);
    return () => subscription.remove();
  }, []);
}
