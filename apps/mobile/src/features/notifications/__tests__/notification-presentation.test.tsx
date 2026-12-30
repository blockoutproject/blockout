import type { PropsWithChildren } from "react";
import { Dimensions } from "react-native";
import { QueryClientProvider } from "@tanstack/react-query";
import {
  cleanup,
  render,
  screen,
  userEvent,
} from "@testing-library/react-native";
import { NotificationResponse } from "../../../../.generated/schemas/index.zod";
import { createQueryClient } from "@/shared/query/query-client";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { AccountSessionProvider } from "@/features/accounts/session/account-session-provider";
import { mockAuth0 } from "@/features/accounts/test-support/native-auth0";
import { initializeV2Installation } from "@/features/onboarding/initialize-v2-installation";
import { ApplicationAccessProvider } from "@/features/access/queries/use-application-access";
import { applicationAccessResponse } from "@/shared/api/test-support/application-access";
import { NotificationItem } from "../components/notification-item";
import { notificationResponse } from "../test-support/notification-data";

jest.mock("@sentry/react-native", () => ({ captureException: jest.fn() }));
jest.mock("@/features/onboarding/initialize-v2-installation", () => ({
  initializeV2Installation: jest.fn(),
}));
jest.mock("@react-native-async-storage/async-storage", () =>
  jest.requireActual(
    "@react-native-async-storage/async-storage/jest/async-storage-mock",
  ),
);
jest.mock("react-native-auth0", () => {
  jest.requireActual("react-native").NativeModules.A0Auth0 = jest.requireActual(
    "@/features/accounts/test-support/native-auth0",
  ).mockAuth0;
  return jest.requireActual("react-native-auth0");
});
jest.mock("expo/fetch", () => ({
  fetch: (...args: unknown[]) => mockFetch(...args),
}));
const mockFetch = jest.fn();
const environment = { ...process.env };
const NativeDateTimeFormat = Intl.DateTimeFormat;
let deviceZone: string;
let client = createQueryClient();

beforeEach(() => {
  client = createQueryClient();
  deviceZone = "Europe/Paris";
  jest.useFakeTimers({ now: new Date("2026-10-28T12:00:00Z") });
  // Only the device zone is controlled; date-specific Intl conversions stay real.
  jest.spyOn(Intl, "DateTimeFormat").mockImplementation(
    (locales, options) =>
      new NativeDateTimeFormat(locales, {
        ...options,
        timeZone: options?.timeZone ?? deviceZone,
      }),
  );
  process.env.EXPO_PUBLIC_API_URL = "https://api.example.invalid";
  process.env.EXPO_PUBLIC_AUTH0_DOMAIN = "identity.example.invalid";
  process.env.EXPO_PUBLIC_AUTH0_CLIENT_ID = "synthetic-client";
  jest.mocked(initializeV2Installation).mockResolvedValue(undefined);
  mockAuth0.hasValidCredentials.mockResolvedValue(false);
  mockFetch
    .mockReset()
    .mockResolvedValue(Response.json(applicationAccessResponse()));
});
afterEach(async () => {
  await cleanup();
  client.clear();
  jest.restoreAllMocks();
  jest.useRealTimers();
  process.env = { ...environment };
});

/** Real theme, admission, session and sporting presentation; HTTP/native identity are controlled. */
function Providers({ children }: Readonly<PropsWithChildren>) {
  return (
    <QueryClientProvider client={client}>
      <ThemeProvider>
        <ApplicationAccessProvider>
          <AccountSessionProvider>{children}</AccountSessionProvider>
        </ApplicationAccessProvider>
      </ThemeProvider>
    </QueryClientProvider>
  );
}

it("offers one Match link with the full receipt, current score and no pool action", async () => {
  // Given
  const row = notificationResponse();
  row.title = "Score final : 3-1.";
  row.match.home.name = "Nantes";
  row.match.away.name = "Tours";
  row.match.result = {
    state: "final",
    homeSets: 3,
    awaySets: 1,
    observedAt: row.createdAt,
  };
  const onPress = jest.fn();

  // When
  await render(<NotificationItem notification={row} onPress={onPress} />, {
    wrapper: Providers,
  });

  // Then
  const link = screen.getByRole("link");
  expect(link).toHaveAccessibleName(
    "Nantes - Tours, 3 à 1. 24 octobre 2026 à 03h02 - non lue",
  );
  expect(screen.getByHintText("Ouvrir la fiche du match")).toBe(link);
  expect(screen.getByText("3")).toBeVisible();
  expect(screen.getByText("1")).toBeVisible();
  expect(screen.queryByText(/Poule A|résultat|score final/i)).toBeNull();
  expect(screen.queryByRole("button")).toBeNull();
  expect(onPress).not.toHaveBeenCalled();
});

it("keeps official notation, replay and zero sets on one link with enlarged text", async () => {
  // Given
  const window = Dimensions.get("window");
  jest
    .spyOn(Dimensions, "get")
    .mockReturnValue({ ...window, width: 320, fontScale: 2 });
  const row = notificationResponse();
  row.family = "result-with-link";
  row.title = "F/P\nRediffusion disponible.";
  row.match.result = {
    state: "final",
    homeSets: 3,
    awaySets: 0,
    specialLabel: "F/P",
    observedAt: row.createdAt,
  };

  // When
  await render(<NotificationItem notification={row} onPress={jest.fn()} />, {
    wrapper: Providers,
  });

  // Then
  expect(screen.getByText("F/P")).toBeVisible();
  expect(screen.getByText("Replay")).toBeVisible();
  expect(screen.getByText("0")).toBeVisible();
  expect(screen.getByRole("link")).toHaveAccessibleName(
    /3 à 0, F\/P, Replay\./,
  );
});

it.each([{ homeSets: 0 }, { awaySets: 3 }, { specialLabel: "F/P" }, {}])(
  "omits missing facts without completing a partial score: %j",
  async (result) => {
    // Given
    const row = notificationResponse();
    row.family = "result-with-link";
    row.title = result.specialLabel ?? "";
    row.match.home.name = "";
    row.match.away.name = " ";
    row.match.result = { state: "final", observedAt: row.createdAt, ...result };

    // When
    await render(
      <NotificationItem
        notification={NotificationResponse.parse(row)}
        onPress={jest.fn()}
      />,
      { wrapper: Providers },
    );

    // Then
    if (row.title) {
      expect(screen.getByText(row.title)).toBeVisible();
    }
    expect(screen.queryByText("Replay")).toBeNull();
    expect(screen.getAllByText("Nom indisponible")).toHaveLength(2);
    expect(screen.getByRole("link")).toHaveAccessibleName(
      /Nom indisponible - Nom indisponible.*non lue$/,
    );
    expect(
      screen.queryByText(/^(0|3|Score indisponible|Résultat particulier)$/),
    ).toBeNull();
  },
);

it("uses the corrected names, confirmed read state and withdrawn score and link", async () => {
  // Given
  const row = notificationResponse();
  row.family = "result-with-link";
  row.title = "Rediffusion disponible.";
  row.match.result = {
    state: "final",
    homeSets: 3,
    awaySets: 0,
    observedAt: row.createdAt,
  };
  const onPress = jest.fn();
  const view = await render(
    <NotificationItem notification={row} onPress={onPress} />,
    { wrapper: Providers },
  );
  expect(screen.getByRole("link")).toHaveAccessibleName(/3 à 0, Replay/);
  const corrected = NotificationResponse.parse({
    ...row,
    read: true,
    title: "",
    match: {
      ...row.match,
      home: { ...row.match.home, name: "Rezé" },
      result: { ...row.match.result, state: "unconfirmed" },
    },
  });

  // When
  await view.rerender(
    <NotificationItem notification={corrected} onPress={onPress} />,
  );

  // Then
  const link = screen.getByRole("link");
  expect(link).toHaveAccessibleName(/^Rezé - Équipe B\. .*- lue$/);
  expect(screen.queryByText(/Replay|Équipe A|^3$|^0$/)).toBeNull();
  expect(onPress).not.toHaveBeenCalled();
});

it.each([
  ["live-link", false, "Live disponible.", "Direct"],
  ["live-link", true, "Live disponible.", null],
  ["post-result-link", true, "Rediffusion disponible.", "Replay"],
  ["result-with-link", true, "", null],
] as const)(
  "uses current video wording for %s with finalized result %s",
  async (family, finalized, title, video) => {
    // Given
    const row = notificationResponse();
    row.family = family;
    row.title = title;
    row.match.result = finalized
      ? { state: "final", observedAt: row.createdAt }
      : undefined;

    // When
    await render(<NotificationItem notification={row} onPress={jest.fn()} />, {
      wrapper: Providers,
    });

    // Then
    if (video) {
      expect(screen.getByText(video)).toBeVisible();
      expect(screen.getByRole("link")).toHaveAccessibleName(new RegExp(video));
    } else {
      expect(screen.queryByText(/Direct|Replay/)).toBeNull();
    }
    expect(screen.queryByText(/disponible\./)).toBeNull();
  },
);

it.each([
  ["2026-03-30T00:03:00+02:00", "Aujourd’hui", "12 min"],
  ["2026-03-30T00:00:00+02:00", "Aujourd’hui", "15 min"],
  ["2026-03-29T23:59:00+02:00", "Hier", null],
  ["2026-03-28T23:59:00+01:00", "7 derniers jours", "28 mars"],
  ["2026-03-24T00:00:00+01:00", "7 derniers jours", "24 mars"],
  ["2026-03-23T23:59:00+01:00", "Plus tôt", "23 mars"],
] as const)(
  "groups %s by local creation day across the spring clock change",
  async (createdAt, heading, receipt) => {
    // Given
    jest.setSystemTime(new Date("2026-03-30T00:15:00+02:00"));
    const row = { ...notificationResponse(), createdAt };

    // When
    await render(<NotificationItem notification={row} onPress={jest.fn()} />, {
      wrapper: Providers,
    });

    // Then
    expect(screen.getByRole("header")).toHaveAccessibleName(heading);
    const link = screen.getByRole("link");
    if (receipt) {
      expect(screen.getByText(receipt)).toBeVisible();
    } else {
      expect(link).toHaveTextContent(/^Équipe A\s*Équipe B\s*F\/P$/);
    }
  },
);

it("moves the same receipt between local periods when the phone zone changes", async () => {
  // Given
  jest.setSystemTime(new Date("2026-03-29T04:30:00Z"));
  const row = { ...notificationResponse(), createdAt: "2026-03-29T01:30:00Z" };
  const onPress = jest.fn();
  const view = await render(
    <NotificationItem notification={row} onPress={onPress} />,
    { wrapper: Providers },
  );
  expect(screen.getByRole("header")).toHaveAccessibleName("Aujourd’hui");
  expect(screen.getByText("3 h")).toBeVisible();
  expect(screen.getByRole("link")).toHaveAccessibleName(/29 mars 2026 à 03h30/);

  // When
  deviceZone = "America/New_York";
  await view.rerender(
    <NotificationItem notification={row} onPress={onPress} />,
  );

  // Then
  expect(screen.getByRole("header")).toHaveAccessibleName("Hier");
  expect(screen.queryByText("3 h")).toBeNull();
  expect(screen.getByRole("link")).toHaveAccessibleName(
    /28 mars 2026 à 21h30 - non lue$/,
  );
  expect(onPress).not.toHaveBeenCalled();
});

it("exposes full team names and blocks a second tap while reading", async () => {
  // Given
  const row = notificationResponse();
  const home = "Volley des Deux Rives et de la Vallée";
  const away = "Club de Volley des Hautes Plaines et des Lacs";
  row.match.home.name = home;
  row.match.away.name = away;
  const onPress = jest.fn();
  const user = userEvent.setup();

  // When
  await render(
    <NotificationItem notification={row} onPress={onPress} pending />,
    { wrapper: Providers },
  );
  const link = screen.getByRole("link");
  await user.press(link);

  // Then
  expect(link).toHaveAccessibleName(
    `${home} - ${away}, F/P. 24 octobre 2026 à 03h02 - non lue`,
  );
  expect(link).toBeDisabled();
  expect(link).toBeBusy();
  expect(onPress).not.toHaveBeenCalled();
});
