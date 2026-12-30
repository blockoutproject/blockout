import type { PropsWithChildren } from "react";
import type { QueryClient } from "@tanstack/react-query";
import { cleanup, act, render, screen } from "@testing-library/react-native";
import { AppState } from "react-native";
import {
  ConsultationProviders,
  consultationPublicClient,
} from "../test-support/consultation-providers";
import { initializeV2Installation } from "@/features/onboarding/initialize-v2-installation";
import { mockAuth0 } from "@/features/accounts/test-support/native-auth0";
import { applicationAccessResponse } from "@/shared/api/test-support/application-access";
import { matchDetail, sportingId } from "../test-support/consultation-data";
import { MatchContext } from "../components/match-context";
import { MatchScreen } from "../screens/match-screen";

jest.mock("@sentry/react-native", () => ({ captureException: jest.fn() }));
jest.mock("@react-native-async-storage/async-storage", () =>
  jest.requireActual(
    "@react-native-async-storage/async-storage/jest/async-storage-mock",
  ),
);
jest.mock("react-native-purchases", () => ({
  __esModule: true,
  default: jest.requireActual("@/features/pro/test-support/native-purchases")
    .mockPurchases,
}));
jest.mock("@/features/onboarding/initialize-v2-installation", () => ({
  initializeV2Installation: jest.fn(),
}));
jest.mock("react-native-auth0", () => {
  jest.requireActual("react-native").NativeModules.A0Auth0 = jest.requireActual(
    "@/features/accounts/test-support/native-auth0",
  ).mockAuth0;
  return jest.requireActual("react-native-auth0");
});
jest.mock("expo-router", () => ({
  ...jest.requireActual("expo-router"),
  useRouter: () => ({ back: jest.fn(), push: jest.fn() }),
  useNavigation: () => ({ isFocused: () => true }),
}));
jest.mock("expo/fetch", () => ({
  fetch: (...args: unknown[]) => mockFetch(...args),
}));
const mockFetch = jest.fn();
const environment = { ...process.env };
const NativeDateTimeFormat = Intl.DateTimeFormat;
let deviceZone: string;
let client: QueryClient;
let publicClient: QueryClient;
let detail = matchDetail();

function captureClient(current: QueryClient) {
  client = current;
}

beforeEach(() => {
  publicClient = consultationPublicClient();
  deviceZone = "Europe/Paris";
  jest.useFakeTimers();
  jest.setSystemTime(new Date("2026-09-10T12:00:00Z"));
  // Only the native default zone is controlled; actual Intl conversion/formatting is exercised.
  jest.spyOn(Intl, "DateTimeFormat").mockImplementation(
    (locales, options) =>
      new NativeDateTimeFormat(locales, {
        ...options,
        timeZone: options?.timeZone ?? deviceZone,
      }),
  );
  process.env.EXPO_PUBLIC_API_URL = "https://api.example.invalid";
  process.env.EXPO_PUBLIC_AUTH0_DOMAIN = "identity.example.invalid";
  process.env.EXPO_PUBLIC_AUTH0_CLIENT_ID = "test-client";
  jest.mocked(initializeV2Installation).mockResolvedValue(undefined);
  mockAuth0.hasValidCredentials.mockResolvedValue(false);
  detail = matchDetail();
  mockFetch
    .mockReset()
    .mockImplementation((url: string) =>
      Promise.resolve(
        Response.json(
          new URL(url).pathname.endsWith("/application-access")
            ? applicationAccessResponse()
            : detail,
        ),
      ),
    );
});
afterEach(async () => {
  await cleanup();
  client?.clear();
  publicClient.clear();
  jest.restoreAllMocks();
  jest.useRealTimers();
  process.env = { ...environment };
});

/** Real feature providers; HTTP, native identity and the device's default zone are controlled. */
function Providers({ children }: Readonly<PropsWithChildren>) {
  return (
    <ConsultationProviders publicClient={publicClient} onClient={captureClient}>
      {children}
    </ConsultationProviders>
  );
}

it("renders a readable unchanged date and meaningful unknown-time label", async () => {
  // Given
  detail.match.schedule = {
    localDate: "2026-09-20",
    observedAt: "2026-09-19T12:00:00Z",
  };
  deviceZone = "America/New_York";

  // When
  await render(<MatchScreen matchId={sportingId} />, { wrapper: Providers });

  // Then
  expect(await screen.findByText("20 septembre 2026")).toBeOnTheScreen();
  expect(
    screen.getByLabelText(
      /^Date et heure : 20 septembre 2026\s+Heure à définir$/,
    ),
  ).toBeOnTheScreen();
  expect(screen.getByText("Heure à définir")).toBeOnTheScreen();
  expect(screen.queryByText(/00h00/)).not.toBeOnTheScreen();
});

it("updates retained match detail to the current phone zone on foreground return", async () => {
  // Given: the actual screen and generated decoder consume a controlled public match.
  detail.match.schedule = {
    localDate: "2026-09-20",
    instant: "2026-09-20T00:30:00+02:00",
    timeZone: "Europe/Paris",
    observedAt: "2026-09-19T12:00:00Z",
  };
  const events = jest.spyOn(AppState, "addEventListener");
  await render(<MatchScreen matchId={sportingId} />, { wrapper: Providers });
  await screen.findByText("20 septembre 2026 à 00h30");
  expect(screen.getByText("00h30")).toBeOnTheScreen();
  const requests = mockFetch.mock.calls.length;

  // When
  deviceZone = "America/New_York";
  await act(() => {
    events.mock.calls.forEach(([event, listener]) => {
      if (event === "change") {
        listener("active");
      }
    });
  });

  // Then: formatting uses the current zone while the match owner also rereads on foreground.
  expect(screen.getByText("19 septembre 2026 à 18h30")).toBeOnTheScreen();
  expect(screen.getByText("19 septembre 2026")).toBeOnTheScreen();
  expect(screen.getByText("18h30")).toBeOnTheScreen();
  expect(screen.queryByText("20 septembre 2026 à 00h30")).not.toBeOnTheScreen();
  expect(mockFetch).toHaveBeenCalledTimes(requests + 1);
});

it.each([
  { instant: "2026-09-20T00:30:00+02:00", expectedTime: "18h30" },
  { instant: undefined, expectedTime: "Heure à définir" },
])(
  "keeps a contribution's match context informational at $expectedTime",
  async ({ instant, expectedTime }) => {
    // Given
    const { match } = detail;
    match.schedule = {
      localDate: "2026-09-20",
      observedAt: "2026-09-19T12:00:00Z",
      instant,
    };

    // When
    await render(
      <MatchContext match={match} displayTimeZone="America/New_York" />,
      { wrapper: Providers },
    );

    // Then
    expect(
      screen.getByRole("header", { name: match.pool.pool.name }),
    ).toBeOnTheScreen();
    expect(screen.getByText(expectedTime)).toBeOnTheScreen();
    expect(screen.queryByRole("link")).not.toBeOnTheScreen();
    expect(screen.queryByText(/septembre/)).not.toBeOnTheScreen();
  },
);

it("keeps the known time beside the date when the result occupies the center", async () => {
  // Given
  detail.match.category = "completed";
  detail.match.schedule = {
    localDate: "2026-12-19",
    instant: "2026-12-19T20:00:00+01:00",
    timeZone: "Europe/Paris",
    observedAt: "2026-12-19T22:00:00Z",
  };
  detail.match.result = {
    state: "final",
    homeSets: 3,
    awaySets: 0,
    observedAt: detail.match.schedule.observedAt,
  };

  // When
  await render(<MatchScreen matchId={sportingId} />, { wrapper: Providers });
  await screen.findByLabelText("Score : 3 à 0");

  // Then
  expect(screen.getByText("19 décembre 2026 à 20h")).toBeOnTheScreen();
  expect(screen.getByText("19 décembre 2026 à 20h00")).toBeOnTheScreen();
  expect(screen.getByText("Date et heure")).toBeOnTheScreen();
});
