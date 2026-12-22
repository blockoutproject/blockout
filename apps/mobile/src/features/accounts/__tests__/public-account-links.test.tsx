import { screen, userEvent } from "@testing-library/react-native";
import { renderRouter } from "expo-router/testing-library";
import { Text } from "react-native";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { PublicAccountLinks } from "../components/public-account-links";
import * as WebBrowser from "expo-web-browser";
import { ActionFeedbackProvider } from "@/shared/components/action-feedback";
import type { PropsWithChildren } from "react";

jest.mock("expo-web-browser", () => ({
  openBrowserAsync: jest.fn(async () => ({ type: "cancel" })),
  WebBrowserResultType: { LOCKED: "locked" },
}));

/** Existing public links use the same theme and event feedback owners as the application root. */
function Owners({ children }: Readonly<PropsWithChildren>) {
  return (
    <ThemeProvider>
      <ActionFeedbackProvider scopeKey="guest">
        {children}
      </ActionFeedbackProvider>
    </ThemeProvider>
  );
}

const originalApiUrl = process.env.EXPO_PUBLIC_API_URL;
beforeEach(() => {
  process.env.EXPO_PUBLIC_API_URL = "https://api.example.invalid";
  jest.mocked(WebBrowser.openBrowserAsync).mockClear();
});
afterEach(() => {
  if (originalApiUrl === undefined) {
    delete process.env.EXPO_PUBLIC_API_URL;
  } else {
    process.env.EXPO_PUBLIC_API_URL = originalApiUrl;
  }
});

it.each([
  ["Conditions d’utilisation", "terms"],
  ["Confidentialité", "privacy"],
])(
  "opens the public native browser from the existing footer: %s",
  async (label, kind) => {
    // Given: the real Router owns the existing account page, not a custom document reader.
    await renderRouter(
      { index: PublicAccountLinks },
      {
        initialUrl: "/",
        wrapper: Owners,
      },
    );
    const user = userEvent.setup();
    const legal = screen.getByRole("link", { name: label });

    // When
    await user.press(legal);

    // Then
    expect(legal).toBeEnabled();
    expect(WebBrowser.openBrowserAsync).toHaveBeenCalledWith(
      `https://api.example.invalid/legals/${kind}`,
    );
    expect(screen).toHavePathname("/");
  },
);

it("opens help without exposing sign-in details in the URL", async () => {
  // Given
  await renderRouter(
    {
      index: () => (
        <PublicAccountLinks
          supportOrigin={{
            screen: "sign-in",
            failureStage: "authentication",
            failureReason: "unavailable",
          }}
        />
      ),
      support: () => <Text>Assistance</Text>,
    },
    {
      initialUrl: "/",
      wrapper: Owners,
    },
  );
  const user = userEvent.setup();

  // When
  await user.press(screen.getByRole("link", { name: "Besoin d’aide ?" }));

  // Then
  expect(await screen.findByText("Assistance")).toBeVisible();
  expect(screen).toHavePathname("/support");
  expect(screen).toHaveSearchParams({});
});
