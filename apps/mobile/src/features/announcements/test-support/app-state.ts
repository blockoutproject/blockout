import { act } from "@testing-library/react-native";
import { AppState, type AppStateStatus } from "react-native";

export function trackAppState() {
  const listeners = new Set<(state: AppStateStatus) => void>();
  jest.spyOn(AppState, "addEventListener").mockImplementation((_, listener) => {
    listeners.add(listener);
    return { remove: () => listeners.delete(listener) };
  });
  return async (state: AppStateStatus) => {
    await act(() => {
      AppState.currentState = state;
      listeners.forEach((listener) => listener(state));
    });
  };
}
