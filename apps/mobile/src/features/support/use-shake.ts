import { Accelerometer } from "expo-sensors";
import { useEffect, useEffectEvent, useRef } from "react";
import { AppState, Platform } from "react-native";

/** Count distinct impulses in one burst using sensor time, even if JS receives samples together. */
function listenForShake(onShake: () => void) {
  let stopped = false;
  let subscription: ReturnType<typeof Accelerometer.addListener> | undefined;
  void Accelerometer.isAvailableAsync()
    .then((available) => {
      if (stopped || !available) {
        return;
      }
      let lastImpulse = -Infinity;
      let impulses = 0;
      Accelerometer.setUpdateInterval(50);
      subscription = Accelerometer.addListener(({ x, y, z, timestamp }) => {
        const gap = timestamp - lastImpulse;
        if (stopped || gap < 0.1 || Math.hypot(x, y, z) < 2) {
          return;
        }
        lastImpulse = timestamp;
        impulses = gap > 0.5 ? 1 : impulses + 1;
        if (impulses === 3) {
          onShake();
        }
      });
    })
    .catch(() => {
      // Profile help remains available without motion input.
    });
  return () => {
    stopped = true;
    subscription?.remove();
  };
}

/** The current support owner decides eligibility and handles confirmation. */
export function useShake(enabled: boolean, onShake: () => void) {
  const report = useEffectEvent(onShake);
  const focused = useRef(true);

  useEffect(() => {
    let active = AppState.currentState === "active";
    let stop: (() => void) | undefined;

    function update() {
      if (enabled && active && focused.current) {
        stop ??= listenForShake(() => report());
      } else {
        stop?.();
        stop = undefined;
      }
    }

    const subscriptions = [
      AppState.addEventListener("change", (next) => {
        active = next === "active";
        update();
      }),
    ];
    // Android can lose focus without leaving the active app state.
    if (Platform.OS === "android") {
      subscriptions.push(
        AppState.addEventListener("blur", () => {
          focused.current = false;
          update();
        }),
        AppState.addEventListener("focus", () => {
          focused.current = true;
          update();
        }),
      );
    }
    update();
    return () => {
      subscriptions.forEach((subscription) => subscription.remove());
      stop?.();
    };
  }, [enabled]);
}
