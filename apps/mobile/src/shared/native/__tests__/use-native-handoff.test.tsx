import { ThemeProvider } from "@/shared/theme/theme-provider";
import { ActionFeedbackProvider } from "@/shared/components/action-feedback";
import type { PropsWithChildren } from "react";
import { act, cleanup, renderHook } from "@testing-library/react-native";
import { Linking } from "react-native";
import { useNativeHandoff } from "../use-native-handoff";

/** Provides the real transient presentation owner for native handoff events. */
function HandoffProviders({ children }: Readonly<PropsWithChildren>) {
  return (
    <ThemeProvider>
      <ActionFeedbackProvider scopeKey="test">
        {children}
      </ActionFeedbackProvider>
    </ThemeProvider>
  );
}

beforeEach(() => jest.spyOn(Linking, "openURL"));
afterEach(async () => {
  await cleanup();
  jest.restoreAllMocks();
});

it("accepts only one native opening for simultaneous requests", async () => {
  // Given
  const destination = "https://example.invalid/resource";
  const opening = Promise.withResolvers<void>();
  jest.mocked(Linking.openURL).mockReturnValue(opening.promise);
  const accepted = jest.fn();
  const { result } = await renderHook(
    () => useNativeHandoff(destination, undefined, accepted),
    {
      wrapper: HandoffProviders,
    },
  );

  // When
  await act(() => {
    void result.current.open();
    void result.current.open();
  });

  // Then
  expect(accepted).toHaveBeenCalledTimes(1);
  expect(Linking.openURL).toHaveBeenCalledTimes(1);
  expect(Linking.openURL).toHaveBeenCalledWith(destination);
  await act(() => opening.resolve());
});
