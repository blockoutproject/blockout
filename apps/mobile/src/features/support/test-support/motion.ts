import { act } from "@testing-library/react-native";
import type { AccelerometerMeasurement } from "expo-sensors";

type Listener = (sample: AccelerometerMeasurement) => void;

const listeners = new Set<Listener>();

export const mockAccelerometer = {
  isAvailableAsync: async () => true,
  setUpdateInterval: jest.fn(),
  addListener(listener: Listener) {
    listeners.add(listener);
    return { remove: () => listeners.delete(listener) };
  },
};

export function shake() {
  return act(() => {
    for (const timestamp of [1, 1.2, 1.4]) {
      listeners.forEach((listener) =>
        listener({ x: 3, y: 0, z: 0, timestamp }),
      );
    }
  });
}
