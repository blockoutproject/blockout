import { Accelerometer, type AccelerometerMeasurement } from "expo-sensors";
import { useEffect, useEffectEvent, useRef } from "react";
import { AppState, Platform } from "react-native";

const minPeakG = 2.2;
// Android can deliver samples 200 ms apart, with a quiet reading between peaks.
const maxGapSeconds = 0.45;

/** Two reversals between strong peaks distinguish a shake from one impact. */
function detectShake(onShake: () => void) {
  let peak: AccelerometerMeasurement | undefined;
  let reversals = 0;

  return (sample: AccelerometerMeasurement) => {
    const { x, y, z, timestamp } = sample;
    if (peak && timestamp - peak.timestamp > maxGapSeconds) {
      peak = undefined;
      reversals = 0;
    }
    if (Math.hypot(x, y, z) < minPeakG) {
      return;
    }
    if (peak && peak.x * x + peak.y * y + peak.z * z < 0) {
      reversals += 1;
      if (reversals === 2) {
        onShake();
      }
    }
    peak = sample;
  };
}

function listenForShake(onShake: () => void) {
  let stopped = false;
  let subscription: ReturnType<typeof Accelerometer.addListener> | undefined;

  void Accelerometer.isAvailableAsync()
    .then((available) => {
      if (available && !stopped) {
        Accelerometer.setUpdateInterval(40);
        subscription = Accelerometer.addListener(detectShake(onShake));
      }
    })
    .catch(() => undefined);

  return () => {
    stopped = true;
    subscription?.remove();
  };
}

/** Each foreground visit starts with a fresh gesture on an eligible screen. */
export function useReportShake(enabled: boolean, onShake: () => void) {
  const report = useEffectEvent(onShake);
  const focused = useRef(true);
  useEffect(() => {
    let stop: (() => void) | undefined;

    function observe() {
      if (enabled && focused.current && AppState.currentState === "active") {
        stop ??= listenForShake(() => report());
      } else {
        stop?.();
        stop = undefined;
      }
    }

    // Android can yield focus to a dialog even while gesture detection is disabled.
    function setFocused(value: boolean) {
      focused.current = value;
      observe();
    }

    const subscriptions = [AppState.addEventListener("change", observe)];
    if (Platform.OS === "android") {
      subscriptions.push(
        AppState.addEventListener("blur", () => setFocused(false)),
        AppState.addEventListener("focus", () => setFocused(true)),
      );
    }
    observe();
    return () => {
      subscriptions.forEach((subscription) => subscription.remove());
      stop?.();
    };
  }, [enabled]);
}
