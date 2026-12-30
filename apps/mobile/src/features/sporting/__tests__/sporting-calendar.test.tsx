import type { PropsWithChildren } from "react";
import { onlineManager, type QueryClient } from "@tanstack/react-query";
import {
  layoutNativeTabs,
  scrollNativeTabs,
} from "@/shared/native/test-support/tab-view-native";
import {
  act,
  cleanup,
  fireEvent,
  render,
  screen,
  userEvent,
  waitFor,
} from "@testing-library/react-native";
import { AppState, Dimensions, Text, View } from "react-native";
import { PagedTabs } from "@/shared/components/paged-tabs";
import type {
  MatchCalendarResponse,
  MatchSummaryResponse,
} from "../../../../.generated/schemas/index.zod";
import {
  ConsultationProviders,
  consultationPublicClient,
} from "../test-support/consultation-providers";
import { initializeV2Installation } from "@/features/onboarding/initialize-v2-installation";
import { mockAuth0 } from "@/features/accounts/test-support/native-auth0";
import { applicationAccessResponse } from "@/shared/api/test-support/application-access";
import {
  clubDetail,
  matchDetail,
  simultaneousMatchDay,
  sportingId,
} from "../test-support/consultation-data";
import { CalendarMatch } from "../components/calendar-match";
import { SportingCalendar } from "../components/sporting-calendar";
import { TeamScreen } from "../screens/team-screen";
import { ClubScreen } from "../screens/club-screen";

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
  // The isolated scene supplies focus; native route animation is verified on device.
  useFocusEffect: (effect: () => void | (() => void)) =>
    jest.requireActual("react").useEffect(effect, [effect]),
  useRouter: () => ({ push: mockPush, back: jest.fn(), canGoBack: () => true }),
  useIsFocused: () => mockFocused,
  useNavigation: () => ({ isFocused: () => mockFocused }),
}));
jest.mock("expo/fetch", () => ({
  fetch: (...args: unknown[]) => mockFetch(...args),
}));
const mockFetch = jest.fn();
const mockPush = jest.fn();
let mockFocused = true;
const environment = { ...process.env };
let client: QueryClient;
let publicClient: QueryClient;
let calendar: MatchCalendarResponse;

function mockDeviceZone() {
  const device = { timeZone: "Europe/Paris" };
  const DateTimeFormat = Intl.DateTimeFormat;
  jest.spyOn(Intl, "DateTimeFormat").mockImplementation(
    (locales, options) =>
      new DateTimeFormat(locales, {
        ...options,
        timeZone: options?.timeZone ?? device.timeZone,
      }),
  );
  return device;
}

function captureClient(current: QueryClient) {
  client = current;
}

beforeEach(() => {
  jest.useFakeTimers({ doNotFake: ["Date"] });
  publicClient = consultationPublicClient();
  mockFetch.mockReset();
  mockPush.mockReset();
  mockFocused = true;
  process.env.EXPO_PUBLIC_API_URL = "https://api.example.invalid";
  process.env.EXPO_PUBLIC_AUTH0_DOMAIN = "identity.example.invalid";
  process.env.EXPO_PUBLIC_AUTH0_CLIENT_ID = "test-client";
  jest.mocked(initializeV2Installation).mockResolvedValue(undefined);
  mockAuth0.hasValidCredentials.mockResolvedValue(false);
  calendar = {
    category: "upcoming",
    timeZone: "Europe/Paris",
    evaluatedAt: "2026-09-19T12:00:00Z",
    days: [
      {
        date: "2026-09-20",
        pools: [{ poolId: sportingId, matches: [matchDetail().match] }],
      },
    ],
  };
  mockFetch.mockImplementation((url: string) =>
    Promise.resolve(
      Response.json(
        new URL(url).pathname.endsWith("/application-access")
          ? applicationAccessResponse()
          : calendar,
      ),
    ),
  );
});
afterEach(async () => {
  await cleanup();
  client?.clear();
  publicClient.clear();
  await act(async () => jest.runOnlyPendingTimersAsync());
  jest.useRealTimers();
  jest.restoreAllMocks();
  process.env = { ...environment };
  onlineManager.setOnline(true);
});

/** Actual theme, access, session and cache; only native identity and HTTP are controlled. */
function Providers({ children }: Readonly<PropsWithChildren>) {
  return (
    <ConsultationProviders publicClient={publicClient} onClient={captureClient}>
      {children}
    </ConsultationProviders>
  );
}

/** Supplies resource screens' real scene ownership for a calendar-only scenario. */
function CalendarTab({ children }: Readonly<PropsWithChildren>) {
  return (
    <PagedTabs
      selected="calendar"
      onSelect={() => undefined}
      tabs={[{ id: "calendar", label: "Calendrier", content: children }]}
    />
  );
}

function renderMatch(match: MatchSummaryResponse) {
  return render(
    <CalendarMatch match={match} displayTimeZone="Europe/Paris" active />,
    { wrapper: Providers },
  );
}

it.each([
  ["upcoming", undefined, "Heure à confirmer"],
  ["upcoming", "2026-10-17T12:00:00Z", "14h00"],
  ["completed", "2026-10-17T12:00:00Z", "Résultat indisponible"],
] as const)(
  "shows and announces a single value without a result in %s at %s",
  async (category, instant, label) => {
    // Given
    const match = matchDetail().match;
    match.category = category;
    match.schedule = { ...match.schedule, localDate: "2026-10-17", instant };

    // When
    await renderMatch(match);

    // Then
    expect(screen.getByText(label)).toBeOnTheScreen();
    expect(
      screen.getByRole("link", {
        name: `Ouvrir le match Home - Away, ${label}`,
      }),
    ).toBeOnTheScreen();
  },
);

it.each([
  ["upcoming", "provisional", { homeSets: 1, awaySets: 0 }, "Score provisoire"],
  ["upcoming", "unconfirmed", { specialLabel: "3/F" }, "Résultat non confirmé"],
  [
    "completed",
    "provisional",
    { specialLabel: "3/F" },
    "Score provisoire - Résultat définitif indisponible",
  ],
  [
    "completed",
    "unconfirmed",
    { homeSets: 1, awaySets: 0 },
    "Résultat non confirmé - Résultat définitif indisponible",
  ],
] as const)(
  "qualifies the published result once in %s for %s",
  async (category, state, score, qualification) => {
    // Given
    const match = matchDetail().match;
    match.category = category;
    match.schedule.instant = "2026-10-25T13:00:00Z";
    match.result = { state, ...score, observedAt: "2026-10-25T14:00:00Z" };

    // When
    await renderMatch(match);

    // Then
    const notation = "specialLabel" in score;
    for (const value of notation ? ["3/F"] : ["1", "0"]) {
      expect(screen.getByText(value)).toBeOnTheScreen();
    }
    expect(screen.getByText(qualification)).toBeOnTheScreen();
    expect(
      screen.getByRole("link", {
        name: `Ouvrir le match Home - Away, ${notation ? "3/F" : "1 à 0"}, ${qualification}`,
      }),
    ).toBeOnTheScreen();
  },
);

it("preserves a published zero beside an unknown total and the official notation", async () => {
  // Given
  const match = matchDetail().match;
  match.category = "completed";
  match.result = {
    state: "final",
    homeSets: 0,
    specialLabel: "Forfait",
    observedAt: "2026-09-19T12:00:00Z",
  };

  // When
  await renderMatch(match);

  // Then
  expect(screen.getByText("0")).toBeOnTheScreen();
  expect(screen.getByText("-")).toBeOnTheScreen();
  expect(screen.getByText("Forfait")).toBeOnTheScreen();
  expect(
    screen.getByRole("link", {
      name: "Ouvrir le match Home - Away, 0 à indisponible, Forfait",
    }),
  ).toBeOnTheScreen();
});

it("opens the exact match from every part of the card and announces both two-line names in full", async () => {
  // Given
  const match: MatchSummaryResponse = {
    ...matchDetail().match,
    category: "completed",
    result: {
      state: "final",
      homeSets: 3,
      awaySets: 0,
      specialLabel: "Forfait",
      observedAt: "2026-09-19T12:00:00Z",
    },
  };
  match.home.name = "Association sportive de la vallée et des deux rives";
  await renderMatch(match);
  const names = [match.home.name, match.away.name].map((name) =>
    screen.getByText(name),
  );
  const surfaces = [
    screen.getByRole("image", { name: `Logo absent : ${match.home.name}` }),
    ...names,
    ...["3", "0", "Forfait"].map((text) => screen.getByText(text)),
  ];
  const user = userEvent.setup();

  // When
  for (const surface of surfaces) {
    await user.press(surface);
  }

  // Then
  for (const name of names) {
    expect(name).toHaveProp("numberOfLines", 2);
    expect(name).toHaveProp("minimumFontScale", 0.6);
  }
  const link = screen.getByRole("link", {
    name: `Ouvrir le match ${match.home.name} - ${match.away.name}, 3 à 0, Forfait`,
  });
  expect(screen.getAllByRole("link")).toEqual([link]);
  expect(mockPush.mock.calls).toEqual(
    surfaces.map(() => [
      { pathname: "/matches/[matchId]", params: { matchId: match.id } },
    ]),
  );
  expect(screen.getByText("Forfait")).toBeOnTheScreen();
  expect(screen.queryByText("Résultat indisponible")).not.toBeOnTheScreen();
});

it("keeps same-name pools distinct without inventing a division or reading its media", async () => {
  // Given
  const { pools } = calendar.days[0];
  const first = pools[0].matches[0];
  const { pool } = first;
  pool.pool.name = "Poule sans division";
  const poolId = "00000000-0000-4000-8000-000000000005";
  pools.push({
    poolId,
    matches: [
      {
        ...first,
        id: "00000000-0000-4000-8000-000000000006",
        pool: { ...pool, pool: { id: poolId, name: pool.pool.name } },
      },
    ],
  });

  // When
  await render(
    <CalendarTab>
      <SportingCalendar
        selection={{ teamId: sportingId, category: "upcoming" }}
      />
    </CalendarTab>,
    { wrapper: Providers },
  );
  await layoutNativeTabs();
  const user = userEvent.setup();
  for (const link of await screen.findAllByRole("link", {
    name: "Poule sans division",
  })) {
    await user.press(link);
  }

  // Then: the shared media slot remains meaningful without a fabricated classification or logo read.
  expect(
    screen.getAllByRole("image", { name: "Logo absent : Poule sans division" }),
  ).toHaveLength(2);
  expect(screen.queryByText(/Féminin|Masculin|Mixte/)).toBeNull();
  expect(mockPush.mock.calls).toEqual(
    pools.map(({ poolId }) => [
      { pathname: "/pools/[poolId]", params: { poolId } },
    ]),
  );
  expect(
    mockFetch.mock.calls
      .map(([url]) => new URL(url).pathname)
      .filter((path) => path !== "/application-access"),
  ).toEqual(["/matches"]);
});

it.each([
  ["team", "upcoming"],
  ["team", "completed"],
  ["club", "upcoming"],
  ["club", "completed"],
  ["pool", "upcoming"],
  ["pool", "completed"],
] as const)(
  "keeps one pool heading and exact simultaneous match links on %s / %s",
  async (kind, category) => {
    // Given
    calendar.category = category;
    calendar.days = [simultaneousMatchDay(category)];
    const [group] = calendar.days[0].pools;
    const [first] = group.matches;
    const selection =
      kind === "pool"
        ? { poolId: group.poolId.toUpperCase() }
        : kind === "club"
          ? { clubId: sportingId, seasonId: first.pool.season.id }
          : { teamId: first.home.id };
    await render(
      <CalendarTab>
        <SportingCalendar selection={{ ...selection, category }} />
      </CalendarTab>,
      { wrapper: Providers },
    );
    await layoutNativeTabs();

    // When
    const user = userEvent.setup();
    const links = await screen.findAllByRole("link", {
      name: /Ouvrir le match/,
    });
    for (const link of links) {
      await user.press(link);
    }

    // Then
    expect(mockPush.mock.calls).toEqual(
      group.matches.map(({ id }) => [
        { pathname: "/matches/[matchId]", params: { matchId: id } },
      ]),
    );
    expect(screen.getAllByRole("link")).toHaveLength(kind === "pool" ? 2 : 3);
    expect(
      screen.getByRole("header", { name: "Samedi 17 octobre 2026" }),
    ).toHaveTextContent(/Samedi\s*17\s*octobre/);
    expect(screen.getByRole("header", { name: "Pool" })).toBeOnTheScreen();
    expect(screen.getByText("Prénationale")).toBeOnTheScreen();
    expect(screen.getByText("Masculin")).toBeOnTheScreen();
    expect(screen.getByText("6 × 6")).toBeOnTheScreen();
    if (kind !== "pool") {
      await user.press(
        screen.getByRole("link", {
          name: "Pool, Prénationale, Masculin, 6 × 6",
        }),
      );
      expect(mockPush).toHaveBeenLastCalledWith({
        pathname: "/pools/[poolId]",
        params: { poolId: group.poolId },
      });
    }
  },
);

it("retains loaded calendar data and its active context through native font-size changes without a reread", async () => {
  // Given: native metrics and the real calendar owner; Legend's geometry remains native evidence.
  const original = {
    window: Dimensions.get("window"),
    screen: Dimensions.get("screen"),
  };
  try {
    await act(async () => {
      Dimensions.set({
        window: { ...original.window, fontScale: 1 },
        screen: { ...original.screen, fontScale: 1 },
      });
    });
    await render(
      <CalendarTab>
        <SportingCalendar
          selection={{ teamId: sportingId, category: "upcoming" }}
        />
      </CalendarTab>,
      { wrapper: Providers },
    );
    await layoutNativeTabs();
    await screen.findByRole("link", { name: /Ouvrir le match Home - Away/ });

    // When: increase native text size, then restore it.
    for (const fontScale of [1.7, 1]) {
      await act(async () => {
        Dimensions.set({
          window: { ...original.window, fontScale },
          screen: { ...original.screen, fontScale },
        });
      });

      // Then: data and current-tab actions stay usable throughout both transitions.
      expect(
        screen.getByRole("link", { name: /Ouvrir le match Home - Away/ }),
      ).toBeOnTheScreen();
      expect(
        screen.getByRole("tab", { name: "Calendrier", selected: true }),
      ).toBeOnTheScreen();
      expect(screen.getByLabelText("Actualiser les données")).toBeEnabled();
    }
    const reads = mockFetch.mock.calls
      .map(([url]) => new URL(url))
      .filter((url) => url.pathname === "/matches");
    expect(reads).toHaveLength(1);
    expect(reads[0].searchParams.get("teamId")).toBe(sportingId);
    expect(reads[0].searchParams.get("category")).toBe("upcoming");
  } finally {
    // Restore global native metrics even if an assertion fails; other scenarios own their viewport.
    await act(async () => Dimensions.set(original));
  }
});

it("reloads an empty calendar through its card and restores native refresh only with matches", async () => {
  // Given: the selected calendar is successfully empty and uses its card action.
  const populated = calendar;
  calendar = { ...calendar, days: [] };
  await render(
    <CalendarTab>
      <SportingCalendar
        selection={{ teamId: sportingId, category: "upcoming" }}
      />
    </CalendarTab>,
    { wrapper: Providers },
  );
  await layoutNativeTabs();
  await screen.findByText("Pas de match pour cette sélection");
  expect(screen.getByLabelText("Actualiser les données")).toBeDisabled();
  const background = Promise.withResolvers<Response>();
  mockFetch.mockImplementationOnce(() => background.promise);

  // When: the existing empty traversal is invalidated outside the button action.
  await act(() => {
    void client.invalidateQueries({ queryKey: ["/matches"] });
  });
  await waitFor(() => expect(client.isFetching()).toBe(1));

  // Then: its Actualiser action stays idle while Query alone owns the background read.
  expect(
    screen.getByRole("button", { name: "Actualiser", busy: false }),
  ).toBeOnTheScreen();
  await act(() => background.resolve(Response.json(calendar)));
  await waitFor(() => expect(client.isFetching()).toBe(0));
  const pending = Promise.withResolvers<Response>();
  mockFetch
    .mockClear()
    .mockImplementation((url: string) =>
      new URL(url).pathname === "/matches"
        ? pending.promise
        : Promise.resolve(Response.json(applicationAccessResponse())),
    );
  const user = userEvent.setup();

  // When: the card repeats only this read and prevents another activation while it is pending.
  await user.press(screen.getByRole("button", { name: "Actualiser" }));
  await user.press(
    screen.getByRole("button", {
      name: "Actualiser",
      busy: true,
      disabled: true,
    }),
  );

  // Then
  expect(mockFetch).toHaveBeenCalledTimes(1);
  const request = new URL(mockFetch.mock.calls[0][0]);
  expect(request.pathname).toBe("/matches");
  expect(request.searchParams.get("teamId")).toBe(sportingId);
  expect(request.searchParams.get("category")).toBe("upcoming");
  expect(screen.getByLabelText("Actualiser les données")).toBeDisabled();
  await act(async () => pending.resolve(Response.json(populated)));
  await screen.findByRole("link", { name: /Ouvrir le match Home - Away/ });
  expect(screen.getByLabelText("Actualiser les données")).toBeEnabled();
  expect(screen.queryByRole("button", { name: "Actualiser" })).toBeNull();
});

it("replaces a cached empty calendar with a retryable error after its next read fails", async () => {
  // Given
  calendar = { ...calendar, days: [] };
  await render(
    <CalendarTab>
      <SportingCalendar
        selection={{ teamId: sportingId, category: "upcoming" }}
      />
    </CalendarTab>,
    { wrapper: Providers },
  );
  await layoutNativeTabs();
  await screen.findByText("Pas de match pour cette sélection");
  mockFetch.mockRejectedValue(new TypeError("offline"));

  // When
  await userEvent.press(screen.getByRole("button", { name: "Actualiser" }));

  // Then
  expect(
    await screen.findByRole("button", { name: "Réessayer" }),
  ).toBeOnTheScreen();
  expect(screen.queryByText("Pas de match pour cette sélection")).toBeNull();
  expect(screen.getAllByRole("alert")).toHaveLength(1);
  mockFetch.mockResolvedValue(Response.json(calendar));

  // When
  await userEvent.press(screen.getByRole("button", { name: "Réessayer" }));

  // Then
  expect(
    await screen.findByText("Pas de match pour cette sélection"),
  ).toBeOnTheScreen();
  expect(screen.queryByRole("alert")).toBeNull();
});

it("does not announce a paused new calendar as loading or successfully empty", async () => {
  // Given
  const opened = await render(
    <CalendarTab>
      <SportingCalendar
        selection={{ teamId: sportingId, category: "upcoming" }}
      />
    </CalendarTab>,
    { wrapper: Providers },
  );
  await layoutNativeTabs();
  await screen.findByRole("link", { name: /Ouvrir le match Home - Away/ });
  await act(async () => onlineManager.setOnline(false));
  mockFetch.mockClear();

  // When
  await opened.rerender(
    <CalendarTab>
      <SportingCalendar
        selection={{ teamId: sportingId, category: "completed" }}
      />
    </CalendarTab>,
  );

  // Then
  expect(
    screen.queryByRole("button", { name: "Réessayer" }),
  ).not.toBeOnTheScreen();
  expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
  expect(screen.queryByRole("progressbar")).toBeNull();
  expect(screen.queryByText("Pas de match pour cette sélection")).toBeNull();
  expect(mockFetch).not.toHaveBeenCalled();
});

it("keeps a disabled calendar idle without a loading announcement or an admitted retry", async () => {
  // Given
  await render(
    <CalendarTab>
      <SportingCalendar
        selection={{ teamId: sportingId, category: "upcoming" }}
        active={false}
      />
    </CalendarTab>,
    { wrapper: Providers },
  );

  // When: the native scene mounts while its read scope remains inactive.
  await layoutNativeTabs();
  expect(screen.queryByRole("alert")).not.toBeOnTheScreen();

  // Then
  expect(
    screen.queryByRole("progressbar", { name: "Chargement des matchs" }),
  ).toBeNull();
  expect(screen.queryByRole("button", { name: "Réessayer" })).toBeNull();
  expect(screen.queryByText("Pas de match pour cette sélection")).toBeNull();
  expect(
    mockFetch.mock.calls.some(([url]) => new URL(url).pathname === "/matches"),
  ).toBe(false);
});

it("uses the device zone on the first active calendar attempt after a deferred mount", async () => {
  // Given: the real calendar stays mounted but inactive while the device travels.
  const device = mockDeviceZone();
  mockFetch.mockImplementation(async (url: string) =>
    new URL(url).pathname.endsWith("/application-access")
      ? Response.json(applicationAccessResponse())
      : Response.json({
          ...calendar,
          timeZone: new URL(url).searchParams.get("timeZone"),
        }),
  );
  const view = await render(
    <CalendarTab>
      <SportingCalendar
        selection={{ teamId: sportingId, category: "upcoming" }}
        active={false}
      />
    </CalendarTab>,
    { wrapper: Providers },
  );
  await layoutNativeTabs();
  expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.filter(
      ([url]) => new URL(url).pathname === "/matches",
    ),
  ).toHaveLength(0);
  device.timeZone = "America/New_York";

  // When
  await view.rerender(
    <CalendarTab>
      <SportingCalendar
        selection={{ teamId: sportingId, category: "upcoming" }}
      />
    </CalendarTab>,
  );

  // Then
  expect(
    await screen.findByRole("link", { name: /Ouvrir le match Home - Away/ }),
  ).toBeOnTheScreen();
  expect(
    mockFetch.mock.calls
      .filter(([url]) => new URL(url).pathname === "/matches")
      .map(([url]) => new URL(url).searchParams.get("timeZone")),
  ).toEqual(["America/New_York"]);
});

it("retains the first attempted zone through departure, failure and explicit Retry despite travel", async () => {
  // Given: the first active attempt is held at the HTTP boundary after a deferred mount.
  const device = mockDeviceZone();
  const pending = Promise.withResolvers<Response>();
  let firstAttempt = true;
  let unavailable = true;
  mockFetch.mockImplementation(async (url: string) => {
    if (new URL(url).pathname.endsWith("/application-access")) {
      return Response.json(applicationAccessResponse());
    }
    if (firstAttempt) {
      firstAttempt = false;
      return pending.promise;
    }
    return unavailable
      ? Response.json({}, { status: 503 })
      : Response.json({
          ...calendar,
          timeZone: new URL(url).searchParams.get("timeZone"),
          days: [],
        });
  });
  const view = await render(
    <CalendarTab>
      <SportingCalendar
        selection={{ teamId: sportingId, category: "upcoming" }}
        active={false}
      />
    </CalendarTab>,
    { wrapper: Providers },
  );
  await layoutNativeTabs();
  expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
  device.timeZone = "America/New_York";

  try {
    // When: travel continues while the first active attempt is still pending.
    await view.rerender(
      <CalendarTab>
        <SportingCalendar
          selection={{ teamId: sportingId, category: "upcoming" }}
        />
      </CalendarTab>,
    );
    await screen.findByRole("progressbar", { name: "Chargement des matchs" });
    device.timeZone = "Asia/Tokyo";
    await view.rerender(
      <CalendarTab>
        <SportingCalendar
          selection={{ teamId: sportingId, category: "upcoming" }}
          active={false}
        />
      </CalendarTab>,
    );
    await act(async () => pending.resolve(Response.json({}, { status: 503 })));
    await view.rerender(
      <CalendarTab>
        <SportingCalendar
          selection={{ teamId: sportingId, category: "upcoming" }}
        />
      </CalendarTab>,
    );

    // Then: returning leaves the failed read intact, with no automatic replay or zone change.
    expect(
      await screen.findByRole("button", { name: "Réessayer", busy: false }),
    ).toBeEnabled();
    const attemptedZones = mockFetch.mock.calls
      .filter(([url]) => new URL(url).pathname === "/matches")
      .map(([url]) => new URL(url).searchParams.get("timeZone"));
    expect(attemptedZones).toEqual(["America/New_York"]);

    // When
    unavailable = false;
    await userEvent.press(screen.getByRole("button", { name: "Réessayer" }));

    // Then
    expect(
      await screen.findByText("Pas de match pour cette sélection"),
    ).toBeOnTheScreen();
    expect(
      new URL(mockFetch.mock.calls.at(-1)?.[0]).searchParams.get("timeZone"),
    ).toBe("America/New_York");
  } finally {
    await act(async () => pending.resolve(Response.json({}, { status: 503 })));
  }
});

it.each([false, true])(
  "keeps failed full refresh on its card after continuation failure = %s",
  async (failedContinuation) => {
    // Given
    if (failedContinuation) {
      calendar = { ...calendar, nextDay: "2026-09-21" };
    }
    await render(
      <CalendarTab>
        <SportingCalendar
          selection={{ teamId: sportingId, category: "upcoming" }}
        />
      </CalendarTab>,
      { wrapper: Providers },
    );
    await layoutNativeTabs();
    await screen.findByRole("link", { name: /Ouvrir le match Home - Away/ });
    mockFetch.mockImplementation((url: string) =>
      new URL(url).pathname.endsWith("/application-access")
        ? Promise.resolve(Response.json(applicationAccessResponse()))
        : Promise.resolve(Response.json({}, { status: 503 })),
    );
    if (failedContinuation) {
      await fireEvent(
        screen.getByRole("link", { name: /Ouvrir le match Home - Away/ }),
        "endReached",
      );
      await screen.findByRole("button", { name: "Réessayer" });
      expect(
        screen.getByRole("link", { name: /Ouvrir le match Home - Away/ }),
      ).toBeOnTheScreen();
    }
    const refreshRead = Promise.withResolvers<Response>();
    mockFetch.mockImplementation((url: string) =>
      new URL(url).pathname.endsWith("/application-access")
        ? Promise.resolve(Response.json(applicationAccessResponse()))
        : refreshRead.promise,
    );
    mockFetch.mockClear();

    // When
    await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

    // Then: an outstanding full refresh keeps the accepted rows and native pull control.
    await waitFor(() =>
      expect(screen.getByLabelText("Actualiser les données")).toBeBusy(),
    );
    expect(
      screen.getByRole("link", { name: /Ouvrir le match Home - Away/ }),
    ).toBeOnTheScreen();
    expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
    expect(
      screen.queryByRole("button", { name: "Réessayer" }),
    ).not.toBeOnTheScreen();
    expect(screen.queryByRole("progressbar")).not.toBeOnTheScreen();

    // When
    await act(() => refreshRead.resolve(Response.json({}, { status: 503 })));
    await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });

    // Then
    expect(
      screen.queryByRole("link", { name: /Ouvrir le match Home - Away/ }),
    ).not.toBeOnTheScreen();
    expect(
      screen.getByRole("button", { name: "Réessayer", busy: false }),
    ).toBeOnTheScreen();
    expect(
      mockFetch.mock.calls
        .map(([url]) => new URL(url))
        .filter((url) => url.pathname === "/matches")
        .map((url) => url.searchParams.get("nextDay")),
    ).toEqual([null]);

    // When
    mockFetch.mockImplementation((url: string) =>
      Promise.resolve(
        Response.json(
          new URL(url).pathname.endsWith("/application-access")
            ? applicationAccessResponse()
            : { ...calendar, days: [], nextDay: undefined },
        ),
      ),
    );
    await userEvent.press(screen.getByRole("button", { name: "Réessayer" }));

    // Then
    await screen.findByText("Pas de match pour cette sélection");
    expect(
      screen.queryByRole("link", { name: /Ouvrir le match Home - Away/ }),
    ).not.toBeOnTheScreen();
  },
);

it("keeps pagination unavailable while a successful first-page replacement is pending", async () => {
  // Given
  calendar = { ...calendar, nextDay: "2026-09-20" };
  await render(
    <CalendarTab>
      <SportingCalendar
        selection={{ teamId: sportingId, category: "upcoming" }}
      />
    </CalendarTab>,
    { wrapper: Providers },
  );
  await layoutNativeTabs();
  await screen.findByRole("link", { name: /Ouvrir le match Home - Away/ });
  const refreshed = Promise.withResolvers<Response>();
  mockFetch.mockReturnValueOnce(refreshed.promise);

  // When: native pull-to-refresh is not expressible through userEvent.
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

  // Then
  await fireEvent(
    screen.getByRole("link", { name: /Ouvrir le match Home - Away/ }),
    "endReached",
  );
  expect(
    screen.queryByRole("button", { name: "Charger les journées suivantes" }),
  ).not.toBeOnTheScreen();
  await act(async () => {
    refreshed.resolve(
      Response.json({ ...calendar, days: [], nextDay: undefined }),
    );
  });
  await screen.findByText("Pas de match pour cette sélection");
  expect(
    mockFetch.mock.calls.filter(
      ([url]) => new URL(url).pathname === "/matches",
    ),
  ).toHaveLength(2);
});

it("updates retained times on return and regroups days only after an explicit refresh", async () => {
  // Given
  const device = mockDeviceZone();
  const events = jest.spyOn(AppState, "addEventListener");
  calendar.days[0].pools[0].matches[0].schedule = {
    localDate: "2026-09-20",
    instant: "2026-09-20T00:30:00+02:00",
    timeZone: "Europe/Paris",
    observedAt: calendar.evaluatedAt,
  };
  await render(
    <CalendarTab>
      <SportingCalendar
        selection={{ teamId: sportingId, category: "upcoming" }}
      />
    </CalendarTab>,
    { wrapper: Providers },
  );
  await layoutNativeTabs();
  await screen.findByRole("link", { name: /Home - Away, 00h30/ });
  const pending = Promise.withResolvers<Response>();
  mockFetch.mockClear().mockReturnValue(pending.promise);

  // When
  device.timeZone = "America/New_York";
  await act(() => {
    events.mock.calls.forEach(([event, listener]) => {
      if (event === "change") {
        listener("active");
      }
    });
  });

  // Then
  expect(
    screen.getByRole("link", { name: /Home - Away, 18h30/ }),
  ).toBeOnTheScreen();
  expect(
    screen.getByRole("header", { name: "Dimanche 20 septembre 2026" }),
  ).toBeOnTheScreen();
  expect(mockFetch).not.toHaveBeenCalled();

  // When
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

  // Then
  expect(
    screen.queryByRole("link", { name: /Ouvrir le match Home - Away/ }),
  ).not.toBeOnTheScreen();
  expect(
    screen.getByRole("progressbar", {
      name: "Chargement des matchs",
      busy: true,
    }),
  ).toBeOnTheScreen();
  expect(screen.getByLabelText("Actualiser les données")).toBeDisabled();

  // When
  await act(async () => pending.resolve(Response.json({}, { status: 500 })));

  // Then
  expect(
    await screen.findByRole("button", { name: "Réessayer" }),
  ).toBeEnabled();
  expect(
    screen.queryByRole("link", { name: /Ouvrir le match Home - Away/ }),
  ).not.toBeOnTheScreen();

  // When
  mockFetch.mockImplementation(async () =>
    Response.json({ ...calendar, timeZone: device.timeZone, days: [] }),
  );
  await userEvent.press(screen.getByRole("button", { name: "Réessayer" }));

  // Then
  await screen.findByText("Pas de match pour cette sélection");
  expect(
    mockFetch.mock.calls.map(([url]) => [
      new URL(url).searchParams.get("timeZone"),
      new URL(url).searchParams.get("nextDay"),
    ]),
  ).toEqual([
    ["America/New_York", null],
    ["America/New_York", null],
  ]);
});

it("keeps calendar rows and controls through failed continuation and retries the same server cursor", async () => {
  // Given: two complete days arrive through the real Query owner, with a controlled continuation failure.
  calendar = { ...calendar, nextDay: "2026-09-21" };
  const nextMatch = {
    ...matchDetail().match,
    id: "00000000-0000-4000-8000-000000000002",
    away: { ...matchDetail().match.away, name: "Next opponent" },
  };
  const nextPage = {
    ...calendar,
    nextDay: undefined,
    days: [
      {
        date: "2026-09-21",
        pools: [{ poolId: sportingId, matches: [nextMatch] }],
      },
    ],
  };
  const retryRead = Promise.withResolvers<Response>();
  let failNext = true;
  mockFetch.mockImplementation((url: string) => {
    const target = new URL(url);
    if (target.pathname.endsWith("/application-access")) {
      return Promise.resolve(Response.json(applicationAccessResponse()));
    }
    if (!target.searchParams.has("nextDay") && failNext) {
      return Promise.resolve(Response.json(calendar));
    }
    if (failNext) {
      return Promise.reject(new TypeError("offline"));
    }
    return retryRead.promise;
  });
  await render(
    <CalendarTab>
      <SportingCalendar
        selection={{ teamId: sportingId, category: "upcoming" }}
      >
        <Text>Calendar controls</Text>
      </SportingCalendar>
    </CalendarTab>,
    { wrapper: Providers },
  );
  await layoutNativeTabs();
  await screen.findByRole("link", { name: /Ouvrir le match Home - Away/ });
  mockFetch.mockClear();

  // When
  await fireEvent(
    screen.getByRole("link", { name: /Ouvrir le match Home - Away/ }),
    "endReached",
  );
  await screen.findByRole("button", {
    name: "Réessayer",
  });
  // Then: the same calendar and its controls remain available at the failed boundary.
  expect(mockFetch).toHaveBeenCalledTimes(1);
  expect(
    screen.getByRole("link", { name: /Ouvrir le match Home - Away/ }),
  ).toBeOnTheScreen();
  expect(screen.getByText("Calendar controls")).toBeOnTheScreen();
  expect(screen.getByText("Une erreur est survenue.")).toBeOnTheScreen();
  expect(screen.queryByRole("alert")).not.toBeOnTheScreen();

  // When: native edge callbacks repeat and an explicit retry fails again.
  await fireEvent(
    screen.getByRole("link", { name: /Ouvrir le match Home - Away/ }),
    "endReached",
  );
  expect(mockFetch).toHaveBeenCalledTimes(1);
  await userEvent.press(screen.getByRole("button", { name: "Réessayer" }));
  await screen.findByRole("button", { name: "Réessayer" });

  // Then
  expect(mockFetch).toHaveBeenCalledTimes(2);
  expect(
    screen.getByRole("link", { name: /Ouvrir le match Home - Away/ }),
  ).toBeOnTheScreen();

  // When
  failNext = false;
  await userEvent.press(screen.getByRole("button", { name: /Réessayer/ }));

  // Then: the retained calendar shows only real continuation progress.
  expect(
    await screen.findByRole("progressbar", { name: "Chargement de la suite…" }),
  ).toBeOnTheScreen();
  expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
  expect(
    screen.getByRole("link", { name: /Ouvrir le match Home - Away/ }),
  ).toBeOnTheScreen();
  expect(screen.getByText("Calendar controls")).toBeOnTheScreen();
  await fireEvent(
    screen.getByRole("link", { name: /Ouvrir le match Home - Away/ }),
    "endReached",
  );
  expect(mockFetch).toHaveBeenCalledTimes(3);

  // When
  await act(() => retryRead.resolve(Response.json(nextPage)));
  await screen.findByRole("link", { name: /Home - Next opponent/ });
  await fireEvent(
    screen.getByRole("link", { name: /Home - Next opponent/ }),
    "endReached",
  );

  // Then: Retry uses the same cursor and actual exhaustion adds no request.
  expect(
    screen.getByRole("link", { name: /Ouvrir le match Home - Away/ }),
  ).toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.map(([url]) =>
      new URL(url).searchParams.get("nextDay"),
    ),
  ).toEqual(["2026-09-21", "2026-09-21", "2026-09-21"]);
  expect(
    screen.queryByRole("button", { name: /Réessayer/ }),
  ).not.toBeOnTheScreen();
  expect(
    screen.queryByRole("button", { name: "Charger les journées suivantes" }),
  ).not.toBeOnTheScreen();
});

it("restarts the calendar when pulled during a failed continuation's Retry", async () => {
  // Given
  calendar = { ...calendar, nextDay: "2026-09-21" };
  await render(
    <CalendarTab>
      <SportingCalendar
        selection={{ teamId: sportingId, category: "upcoming" }}
      />
    </CalendarTab>,
    { wrapper: Providers },
  );
  await layoutNativeTabs();
  const match = await screen.findByRole("link", {
    name: /Ouvrir le match Home - Away/,
  });
  mockFetch.mockResolvedValueOnce(Response.json({}, { status: 503 }));
  await fireEvent(match, "endReached");
  const retry = await screen.findByRole("button", { name: "Réessayer" });
  const continuation = Promise.withResolvers<Response>();
  mockFetch
    .mockClear()
    .mockImplementation((url: string) =>
      new URL(url).searchParams.has("nextDay")
        ? continuation.promise
        : Promise.resolve(
            Response.json({ ...calendar, days: [], nextDay: undefined }),
          ),
    );
  await userEvent.press(retry);
  await screen.findByRole("progressbar", { name: "Chargement de la suite…" });

  try {
    // When
    await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

    // Then
    expect(
      mockFetch.mock.calls.map(([url]) =>
        new URL(url).searchParams.get("nextDay"),
      ),
    ).toEqual(["2026-09-21", null]);
    expect(
      await screen.findByText("Pas de match pour cette sélection"),
    ).toBeOnTheScreen();
  } finally {
    await act(() => continuation.resolve(Response.json(calendar)));
  }
  expect(
    screen.getByText("Pas de match pour cette sélection"),
  ).toBeOnTheScreen();
});

it("does not append from a covered or inactive calendar", async () => {
  // Given: the real calendar has accepted rows and an available continuation.
  calendar = { ...calendar, nextDay: "2026-09-21" };
  mockFetch.mockImplementation(async (url: string) =>
    new URL(url).pathname.endsWith("/application-access")
      ? Response.json(applicationAccessResponse())
      : Response.json(calendar),
  );
  const view = await render(
    <CalendarTab>
      <SportingCalendar
        selection={{ teamId: sportingId, category: "upcoming" }}
      />
    </CalendarTab>,
    { wrapper: Providers },
  );
  await layoutNativeTabs();
  await screen.findByRole("link", { name: /Ouvrir le match Home - Away/ });
  mockFetch.mockClear();

  // When: the route is covered while its selected calendar stays mounted.
  mockFocused = false;
  await fireEvent(
    screen.getByRole("link", { name: /Ouvrir le match Home - Away/ }),
    "endReached",
  );

  // Then
  expect(mockFetch).not.toHaveBeenCalled();
  mockFocused = true;

  // When: a retained but inactive calendar receives a native end-of-list event.
  await view.rerender(
    <CalendarTab>
      <SportingCalendar
        selection={{ teamId: sportingId, category: "upcoming" }}
        active={false}
      />
    </CalendarTab>,
  );
  await fireEvent(
    screen.getByRole("link", { name: /Ouvrir le match Home - Away/ }),
    "endReached",
  );

  // Then
  expect(mockFetch).not.toHaveBeenCalled();

  expect(
    mockFetch.mock.calls.filter(([url]) =>
      new URL(url).searchParams.has("nextDay"),
    ),
  ).toHaveLength(0);
});

it("keeps a delayed cursor failure in its original scene after departure", async () => {
  // Given: the real calendar owner has usable rows and a pending continuation.
  calendar = { ...calendar, nextDay: "2026-09-21" };
  const pending = Promise.withResolvers<Response>();
  mockFetch.mockImplementation((url: string) => {
    const target = new URL(url);
    if (target.pathname.endsWith("/application-access")) {
      return Promise.resolve(Response.json(applicationAccessResponse()));
    }
    return target.searchParams.has("nextDay")
      ? pending.promise
      : Promise.resolve(Response.json(calendar));
  });
  const view = await render(
    <CalendarTab>
      <SportingCalendar
        selection={{ teamId: sportingId, category: "upcoming" }}
      />
    </CalendarTab>,
    { wrapper: Providers },
  );
  await layoutNativeTabs();
  await screen.findByRole("link", { name: /Ouvrir le match Home - Away/ });
  mockFetch.mockClear();
  await fireEvent(
    screen.getByRole("link", { name: /Ouvrir le match Home - Away/ }),
    "endReached",
  );
  await waitFor(() => expect(mockFetch).toHaveBeenCalledTimes(1));

  // Then: continuation keeps the accepted match beside its compact generic progress line.
  expect(
    await screen.findByRole("progressbar", {
      name: "Chargement de la suite…",
      busy: true,
    }),
  ).toBeOnTheScreen();
  expect(screen.getByText("Chargement de la suite…")).toBeOnTheScreen();
  expect(
    screen.getByRole("link", { name: /Ouvrir le match Home - Away/ }),
  ).toBeOnTheScreen();

  // When: the scene remains mounted but loses selection before its request fails.
  await view.rerender(
    <CalendarTab>
      <SportingCalendar
        selection={{ teamId: sportingId, category: "upcoming" }}
        active={false}
      />
    </CalendarTab>,
  );
  await act(async () => pending.resolve(Response.json({}, { status: 503 })));
  await waitFor(() => expect(client.isFetching()).toBe(0));
  await screen.findByRole("button", { name: "Réessayer" });

  // Then: the failed content stays scoped, with retained cursor and no request from the inactive scene.
  expect(
    screen.queryByRole("link", { name: /Ouvrir le match Home - Away/ }),
  ).toBeOnTheScreen();
  await userEvent.press(
    await screen.findByRole("button", { name: "Réessayer" }),
  );
  expect(
    mockFetch.mock.calls
      .map(([url]) => new URL(url))
      .filter((url) => url.pathname === "/matches")
      .map((url) => url.searchParams.get("nextDay")),
  ).toEqual(["2026-09-21"]);
  expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
});

it("keeps a pending former selection refresh outside the newly selected calendar", async () => {
  // Given: another retained observer keeps the original read alive when the visible selection changes.
  const nextTeam = "00000000-0000-4000-8000-000000000009";
  const pending = Promise.withResolvers<Response>();
  const started = Promise.withResolvers<void>();
  let holdOriginal = false;
  const nextCalendar = {
    ...calendar,
    days: [
      {
        ...calendar.days[0],
        pools: [
          {
            ...calendar.days[0].pools[0],
            matches: [
              {
                ...matchDetail().match,
                home: { id: nextTeam, name: "Current team" },
              },
            ],
          },
        ],
      },
    ],
  };
  mockFetch.mockImplementation((url: string) => {
    const target = new URL(url);
    if (target.pathname.endsWith("/application-access")) {
      return Promise.resolve(Response.json(applicationAccessResponse()));
    }
    if (target.searchParams.get("teamId") === nextTeam) {
      return Promise.resolve(Response.json(nextCalendar));
    }
    if (holdOriginal) {
      started.resolve();
      return pending.promise;
    }
    return Promise.resolve(Response.json(calendar));
  });

  /** A covered, retained observer uses the same real Query resource as the visible original scene. */
  function calendars(teamId: string) {
    return (
      <>
        <View
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
        >
          <SportingCalendar
            selection={{ teamId: sportingId, category: "upcoming" }}
            active={false}
          />
        </View>
        <CalendarTab>
          <SportingCalendar selection={{ teamId, category: "upcoming" }} />
        </CalendarTab>
      </>
    );
  }

  const view = await render(calendars(sportingId), { wrapper: Providers });
  await layoutNativeTabs();
  await screen.findByRole("link", { name: /Ouvrir le match Home - Away/ });
  holdOriginal = true;
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");
  await act(() => started.promise);

  // When: current intent changes while the former selection still has a legitimate mounted observer.
  try {
    await view.rerender(calendars(nextTeam));
    await screen.findByRole("link", {
      name: /Ouvrir le match Current team - Away/,
    });
    expect(screen.getByLabelText("Actualiser les données")).not.toBeBusy();
  } finally {
    await act(async () => pending.resolve(Response.json({}, { status: 503 })));
  }
  await waitFor(() => expect(client.isFetching()).toBe(0));

  // Then: current rows remain usable and a former read never announces an error in their context.
  expect(
    screen.getByRole("link", { name: /Ouvrir le match Current team - Away/ }),
  ).toBeOnTheScreen();
  expect(
    screen.queryByRole("alert", {
      name: "Une erreur est survenue. Veuillez réessayer plus tard.",
    }),
  ).toBeNull();
});

it("pages from club information through teams to the calendar and back without rereading common data", async () => {
  // Given
  const club = clubDetail();
  club.seasons = [matchDetail().match.pool.season];
  mockFetch.mockImplementation((url: string) => {
    /** Routes controlled HTTP by the scenario’s exact sporting resource. */
    function calendarResponse() {
      if (path.endsWith("/application-access")) {
        return applicationAccessResponse();
      }
      if (path.endsWith(`/clubs/${sportingId}/teams`)) {
        return { seasonId: club.seasons[0].id, items: [] };
      }
      if (path.endsWith(`/clubs/${sportingId}`)) {
        return club;
      }
      return calendar;
    }

    const path = new URL(url).pathname;
    return Promise.resolve(Response.json(calendarResponse()));
  });
  await render(<ClubScreen clubId={sportingId} />, { wrapper: Providers });
  await screen.findByRole("tab", { name: "Infos" });
  await layoutNativeTabs();
  await screen.findByText("Coordonnées");

  // When: the native pager selects all resource tabs, including retained neighbour panels.
  await scrollNativeTabs(1, true);
  await screen.findByText("Pas d’équipe à afficher cette saison");
  await scrollNativeTabs(2, true);
  await screen.findByRole("link", { name: /Ouvrir le match Home - Away/ });
  await scrollNativeTabs(1, true);

  // Then
  expect(
    await screen.findByRole("tab", { name: "Équipes", selected: true }),
  ).toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.filter(
      ([url]) => new URL(url).pathname === `/clubs/${sportingId}`,
    ),
  ).toHaveLength(1);
  expect(
    mockFetch.mock.calls.filter(
      ([url]) => new URL(url).pathname === `/clubs/${sportingId}/teams`,
    ),
  ).toHaveLength(1);
});

it("loads calendar tabs lazily and refreshes only the active calendar through generated consumers", async () => {
  // Given
  const team = {
    team: {
      team: calendar.days[0].pools[0].matches[0].home,
      season: { id: sportingId, label: "2026/2027", startYear: 2026 },
      classification: {},
      professional: true,
    },
    participations: [],
  };
  mockFetch.mockImplementation((url: string) => {
    /** Routes controlled HTTP by the scenario’s exact sporting resource. */
    function calendarResponse() {
      if (new URL(url).pathname.endsWith("/application-access")) {
        return applicationAccessResponse();
      }
      if (new URL(url).pathname.endsWith(`/teams/${sportingId}`)) {
        return team;
      }
      return calendar;
    }

    return Promise.resolve(Response.json(calendarResponse()));
  });
  await render(<TeamScreen teamId={sportingId} />, { wrapper: Providers });
  await screen.findByRole("tab", { name: "À venir" });
  await layoutNativeTabs();
  await screen.findByRole("link", { name: /Ouvrir le match Home - Away/ });
  const requests = mockFetch.mock.calls.length;

  // When
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");
  await waitFor(() => expect(mockFetch.mock.calls.length).toBe(requests + 1));

  // Then
  expect(new URL(mockFetch.mock.calls.at(-1)?.[0]).pathname).toBe("/matches");
  expect(
    mockFetch.mock.calls.filter(
      ([url]) => new URL(url).pathname === `/teams/${sportingId}`,
    ),
  ).toHaveLength(1);
  expect(
    mockFetch.mock.calls.filter(
      ([url]) => new URL(url).searchParams.get("category") === "completed",
    ),
  ).toHaveLength(0);

  // When: a visited sibling stays mounted, but only the newly displayed category refreshes.
  await userEvent.press(screen.getByRole("tab", { name: "Terminés" }));
  await screen.findByRole("tab", { name: "Terminés", selected: true });
  await waitFor(() =>
    expect(
      mockFetch.mock.calls.filter(
        ([url]) => new URL(url).searchParams.get("category") === "completed",
      ),
    ).toHaveLength(1),
  );
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

  // Then
  await waitFor(() =>
    expect(
      mockFetch.mock.calls.filter(
        ([url]) => new URL(url).searchParams.get("category") === "completed",
      ),
    ).toHaveLength(2),
  );
  expect(
    mockFetch.mock.calls.filter(
      ([url]) => new URL(url).searchParams.get("category") === "upcoming",
    ),
  ).toHaveLength(2);
  expect(
    mockFetch.mock.calls.filter(
      ([url]) => new URL(url).pathname === `/teams/${sportingId}`,
    ),
  ).toHaveLength(1);
});

it("changes calendar category with the native horizontal pager without rereading page information", async () => {
  // Given
  const team = {
    team: {
      team: calendar.days[0].pools[0].matches[0].home,
      season: { id: sportingId, label: "2026/2027", startYear: 2026 },
      classification: {},
      professional: true,
    },
    participations: [],
  };
  mockFetch.mockImplementation((url: string) => {
    /** Routes controlled HTTP by the scenario’s exact sporting resource. */
    function calendarResponse() {
      if (new URL(url).pathname.endsWith("/application-access")) {
        return applicationAccessResponse();
      }
      if (new URL(url).pathname.endsWith(`/teams/${sportingId}`)) {
        return team;
      }
      return calendar;
    }

    return Promise.resolve(Response.json(calendarResponse()));
  });
  await render(<TeamScreen teamId={sportingId} />, { wrapper: Providers });
  await screen.findByRole("tab", { name: "À venir" });
  await layoutNativeTabs();
  await screen.findByRole("link", { name: /Ouvrir le match Home - Away/ });

  // When: native page settlement is not expressible with userEvent.
  await scrollNativeTabs(1, true);

  // Then
  await waitFor(() =>
    expect(
      screen.getByRole("tab", { name: "Terminés", selected: true }),
    ).toBeOnTheScreen(),
  );
  expect(
    mockFetch.mock.calls.filter(
      ([url]) => new URL(url).pathname === `/teams/${sportingId}`,
    ),
  ).toHaveLength(1);
});
