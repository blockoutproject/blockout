import { useEffect, useState } from "react";
import { AccessibilityInfo, Platform } from "react-native";

/** Keep iOS surfaces opaque until the system reports the preference. */
export function useReduceTransparency() {
  const [opaque, setOpaque] = useState(Platform.OS === "ios");
  useEffect(() => {
    if (Platform.OS !== "ios") {
      return;
    }
    let pending = true;
    const subscription = AccessibilityInfo.addEventListener(
      "reduceTransparencyChanged",
      (enabled) => {
        pending = false;
        setOpaque(enabled);
      },
    );
    void AccessibilityInfo.isReduceTransparencyEnabled().then(
      (enabled) => {
        if (pending) {
          setOpaque(enabled);
        }
      },
      () => {
        // Keep a solid background until iOS reports the preference.
      },
    );
    return () => {
      pending = false;
      subscription.remove();
    };
  }, []);
  return opaque;
}
