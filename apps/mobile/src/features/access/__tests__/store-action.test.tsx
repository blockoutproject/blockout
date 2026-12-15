import { ActionFeedbackProvider } from "@/shared/components/action-feedback";
import { TECHNICAL_ERROR } from "@/shared/components/error-copy";
import {
  act,
  cleanup,
  render,
  screen,
  userEvent,
} from "@testing-library/react-native";
import { Linking } from "react-native";
import { StoreAction } from "../components/store-action";
import { ThemeProvider } from "@/shared/theme/theme-provider";

afterEach(async () => {
  await cleanup();
  jest.restoreAllMocks();
});

it("waits for native opening before permitting an explicit retry after failure", async () => {
  // Given
  const opening = Promise.withResolvers<void>();
  const open = jest
    .spyOn(Linking, "openURL")
    .mockReturnValueOnce(opening.promise)
    .mockResolvedValue(undefined);
  const url = "https://apps.apple.com/app/id0";
  const user = userEvent.setup();
  await render(
    <ThemeProvider>
      <ActionFeedbackProvider scopeKey="test">
        <StoreAction url={url} />
      </ActionFeedbackProvider>
    </ThemeProvider>,
  );

  // When the second press arrives during the native handoff.
  const action = screen.getByRole("button", {
    name: "Mettre à jour l’application",
  });
  await user.press(action);
  expect(action).toBeBusy();
  expect(action).toBeDisabled();
  await user.press(action);
  expect(open.mock.calls).toEqual([[url]]);
  await act(async () => opening.reject(new Error("Store unavailable")));

  // Then only a new press retries the failed request.
  expect(
    await screen.findByRole("alert", { name: TECHNICAL_ERROR }),
  ).toBeVisible();
  expect(action).toBeEnabled();
  expect(action).not.toBeBusy();
  expect(open).toHaveBeenCalledTimes(1);
  await user.press(action);
  expect(open.mock.calls).toEqual([[url], [url]]);
  expect(screen.queryByRole("alert")).toBeNull();
  expect(action).toBeEnabled();
});
