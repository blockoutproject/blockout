import {
  useLayoutEffect,
  useState as useQueryFixtureState,
  type PropsWithChildren as QueryFixtureProps,
  type ReactElement,
} from "react";
import {
  onlineManager,
  useQueryClient,
  type QueryClient,
} from "@tanstack/react-query";
import {
  layoutNativeTabs,
  scrollNativeTabs,
} from "@/shared/native/test-support/tab-view-native";
import { AdvertisingProviders } from "@/features/advertising/test-support/advertising-providers";
import * as proSessionModule from "@/features/pro/pro-session";
import { prepareProNativeIO } from "@/features/pro/test-support/pro-harness";
import { ActionFeedbackProvider } from "@/shared/components/action-feedback";
import { Button } from "@/shared/components/button";
import { QueryClientProvider } from "@tanstack/react-query";
import {
  act,
  cleanup,
  fireEvent,
  render,
  screen,
  userEvent,
  waitFor,
  within,
} from "@testing-library/react-native";
import { Linking, Text } from "react-native";
import { GestureHandlerRootView } from "react-native-gesture-handler";
import { SafeAreaProvider } from "react-native-safe-area-context";
import type {
  ClubDetailResponse,
  TeamDetailResponse,
  PoolDetailResponse,
} from "../../../../.generated/schemas/index.zod";
import {
  getGetApplicationAccessQueryKey,
  getGetClubQueryKey,
  getGetPoolQueryKey,
  getGetPoolStandingsQueryKey,
  getGetTeamQueryKey,
} from "../../../../.generated/mobile";
import { createQueryClient } from "@/shared/query/query-client";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import {
  AccountSessionProvider,
  useAccountSession,
} from "@/features/accounts/session/account-session-provider";
import type { AccountSession } from "@/features/accounts";
import { accountResponse } from "@/features/accounts/test-support/account-response";
import { ownContributions } from "@/features/contributions/test-support/contribution-data";
import { emptyClubContacts } from "@/features/sporting-administration/test-support/club-contacts";
import { supportContext } from "@/features/support/model/support-context";
import TeamRoute from "@/app/(ordinary)/(tabs)/(discovery,home,notifications,profile)/teams/[teamId]";
import PoolRoute from "@/app/(ordinary)/(tabs)/(discovery,home,notifications,profile)/pools/[poolId]";
import PresentationRoute from "@/app/(operations)/administration/presentation/[kind]/[id]";
import { renderRouter } from "expo-router/testing-library";
import { router, Stack } from "expo-router";
import ClubSeasonRoute from "@/app/(ordinary)/(sheets)/club-season";
import { sheetScreenOptions } from "@/shared/components/sheet";
import { ClubSeasonProvider } from "../components/club-season-sheet";
import { initializeV2Installation } from "@/features/onboarding/initialize-v2-installation";
import {
  credentialsFor,
  mockAuth0,
} from "@/features/accounts/test-support/native-auth0";
import { ApplicationAccessProvider } from "@/features/access/queries/use-application-access";
import { applicationAccessResponse } from "@/shared/api/test-support/application-access";
import * as nativePreview from "@/shared/api/binary-image-preview";
import {
  clubDetail,
  matchDetail,
  sportingId,
} from "../test-support/consultation-data";
import { ClubScreen } from "../screens/club-screen";
import { TeamScreen } from "../screens/team-screen";
import { PoolScreen } from "../screens/pool-screen";
import { MatchScreen } from "../screens/match-screen";
import { MatchSummary } from "../components/match-summary";
import { MatchSetScores } from "../components/match-set-scores";
import { MatchLogo } from "../components/sporting-identity";
import { SportingEntityCard } from "../entity-card";

jest.mock("@sentry/react-native", () => ({ captureException: jest.fn() }));
jest.mock("react-native-keyboard-controller", () =>
  jest.requireActual("react-native-keyboard-controller/jest"),
);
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
  // Isolated pages control the native navigation boundary; real route scenarios retain Router focus.
  useFocusEffect: (effect: () => void | (() => void)) =>
    mockRouting
      ? jest.requireActual("expo-router").useFocusEffect(effect)
      : jest.requireActual("react").useEffect(effect, [effect]),
  useRouter: () =>
    mockRouting
      ? jest.requireActual("expo-router").useRouter()
      : { back: mockBack, push: mockPush, canGoBack: () => true },
  useIsFocused: () =>
    mockRouting ? jest.requireActual("expo-router").useIsFocused() : true,
  useNavigation: () =>
    mockRouting
      ? jest.requireActual("expo-router").useNavigation()
      : { isFocused: () => true },
  useLocalSearchParams: () =>
    mockRouting
      ? jest.requireActual("expo-router").useLocalSearchParams()
      : mockRouteParams,
}));
jest.mock("expo/fetch", () => ({
  fetch: (...args: unknown[]) => mockFetch(...args),
}));
const mockFetch = jest.fn();
const mockPush = jest.fn();
const mockBack = jest.fn();
const mockRouteParams = { teamId: sportingId, poolId: sportingId };
let mockRouting = false;
const environment = { ...process.env };
const season = {
  id: "00000000-0000-4000-8000-000000000010",
  label: "2027/2028",
  startYear: 2027,
};
const olderSeason = {
  id: "00000000-0000-4000-8000-000000000011",
  label: "2026/2027",
  startYear: 2026,
};
const secondPoolId = "00000000-0000-4000-8000-000000000012";
let client: QueryClient;
let publicClient = createQueryClient();
let club: ClubDetailResponse;
let team: TeamDetailResponse;
let pool: PoolDetailResponse;
let match = matchDetail();
let account = accountResponse();
let contributions = ownContributions();
let following = false;
let session: AccountSession;

/** Controlled HTTP only; the screens use real generated decoders, Query, access and session owners. */
function reads(url: string, request?: RequestInit): Promise<Response> {
  /** Adds only the resource discriminant required by the controlled editor response. */
  function presentationResourceKind() {
    if (path.includes("/clubs/")) {
      return { kind: "club" };
    }
    if (path.includes("/teams/")) {
      return { kind: "team" };
    }
    return {};
  }

  const parsed = new URL(url);
  const path = parsed.pathname;
  if (path.endsWith("/application-access")) {
    return Promise.resolve(Response.json(applicationAccessResponse()));
  }
  switch (path) {
    case "/accounts/me":
      return Promise.resolve(Response.json(account));
    case "/matches":
      return Promise.resolve(
        Response.json({
          category: parsed.searchParams.get("category"),
          timeZone: parsed.searchParams.get("timeZone"),
          evaluatedAt: "2026-10-25T12:00:00Z",
          days: [],
        }),
      );
  }
  if (path.endsWith("/presentation")) {
    return Promise.resolve(
      Response.json({
        id: sportingId,
        ...presentationResourceKind(),
        names: {
          sourceName: "Source",
          effectiveName: "Presented name",
          manualName: "Presented name",
          effectiveShortName: "Short",
          manualShortName: null,
        },
        ...(!path.includes("/pools/")
          ? {
              logo: { effectiveUrl: null, manualUrl: null, automaticUrl: null },
            }
          : {}),
      }),
    );
  }
  if (path === `/administration/clubs/${sportingId}/contacts`) {
    return Promise.resolve(Response.json(emptyClubContacts(sportingId)));
  }
  if (path.endsWith("/follower-count")) {
    return Promise.resolve(Response.json({ count: following ? 8 : 7 }));
  }
  if (path.includes("/team-follows/") || path.includes("/pool-follows/")) {
    return followResponse(request);
  }

  if (path.includes("/stream-contributions")) {
    return Promise.resolve(Response.json(contributions));
  }
  if (path.endsWith(`/clubs/${sportingId}/teams`)) {
    return Promise.resolve(
      Response.json({
        seasonId: parsed.searchParams.get("seasonId"),
        items: [
          {
            ...team.team,
            season:
              parsed.searchParams.get("seasonId") === olderSeason.id
                ? olderSeason
                : season,
          },
        ],
      }),
    );
  }
  if (path.endsWith("/standings")) {
    return Promise.resolve(
      Response.json({
        poolId: path.split("/")[2],
        availability: "not-published",
        columns: [],
        rows: [],
      }),
    );
  }
  const resources: Record<string, unknown> = {
    [`/clubs/${sportingId}`]: club,
    [`/teams/${sportingId}`]: team,
    [`/pools/${sportingId}`]: pool,
    [`/matches/${sportingId}`]: match,
  };
  const resource = Object.entries(resources).find(([suffix]) =>
    path.endsWith(suffix),
  )?.[1];
  if (resource) {
    return Promise.resolve(Response.json(resource));
  }
  throw new Error(`Unexpected controlled request ${path}`);
}

/** Applies the controlled follow write before returning the same route's current relation. */
function followResponse(request?: RequestInit) {
  if (request?.method === "PUT") {
    following = JSON.parse(String(request.body)).following;
  }
  return Promise.resolve(Response.json({ following }));
}

/** Retrieves the real private lifetime client; failure scenarios explicitly disable read retries. */
function PrivateQueries({ children }: Readonly<QueryFixtureProps>) {
  const current = useQueryClient();
  const currentSession = useAccountSession();
  // Configure this fresh real client before descendant public observers start their first request.
  useQueryFixtureState(() => {
    current.setQueryDefaults([], { retry: false });
    return true;
  });
  useLayoutEffect(() => {
    client = current;
    session = currentSession;
  }, [current, currentSession]);
  return children;
}

beforeEach(() => {
  jest.useFakeTimers();
  jest.replaceProperty(
    proSessionModule,
    "proSession",
    proSessionModule.createProSession(),
  );
  prepareProNativeIO();
  publicClient = createQueryClient();
  match = matchDetail();
  account = accountResponse();
  contributions = ownContributions();
  following = false;
  mockRouting = false;
  process.env.EXPO_PUBLIC_API_URL = "https://api.example.invalid";
  process.env.EXPO_PUBLIC_AUTH0_DOMAIN = "identity.example.invalid";
  process.env.EXPO_PUBLIC_AUTH0_CLIENT_ID = "test-client";
  jest.mocked(initializeV2Installation).mockResolvedValue(undefined);
  mockAuth0.hasValidCredentials.mockReset().mockResolvedValue(false);
  mockAuth0.getCredentials
    .mockReset()
    .mockResolvedValue(credentialsFor("auth0|sporting-viewer"));
  mockAuth0.clearCredentials.mockReset().mockResolvedValue();
  mockAuth0.webAuthLogout.mockReset().mockResolvedValue();
  mockPush.mockReset();
  mockBack.mockReset();
  club = {
    ...clubDetail("Volley des Deux Rives"),
    seasons: [season, olderSeason],
  };
  pool = { pool: { ...matchDetail().match.pool, season } };
  team = {
    team: {
      team: { id: sportingId, name: "Équipe des Deux Rives" },
      season,
      classification: {},
      professional: true,
    },
    participations: [
      pool.pool,
      {
        ...pool.pool,
        pool: { id: secondPoolId, name: "Pool" },
        phaseName: "Phase finale",
      },
    ],
  };
  mockFetch.mockReset().mockImplementation(reads);
});
afterEach(async () => {
  await cleanup();
  client?.clear();
  publicClient.clear();
  onlineManager.setOnline(true);
  // Jest owns pending native/Query batching; restore real time only after unmounted work is drained.
  await act(async () => jest.runOnlyPendingTimersAsync());
  jest.useRealTimers();
  process.env = { ...environment };
  jest.restoreAllMocks();
});

it.each([
  {
    kind: "team",
    initialTab: "À venir",
    path: "/matches",
    loadingLabel: "Chargement des matchs",
    emptyLabel: "Pas de match pour cette sélection",
  },
  {
    kind: "pool",
    initialTab: "Classement",
    path: `/pools/${sportingId}/standings`,
    loadingLabel: "Chargement du classement",
    emptyLabel: "Le classement est vide",
  },
] as const)(
  "admits the $kind common context while its $initialTab tab loads",
  async ({ kind, initialTab, path, loadingLabel, emptyLabel }) => {
    // Given: the actual first scene owns its read; only its HTTP completion is held.
    const firstRead = Promise.withResolvers<Response>();
    mockFetch.mockImplementation((url: string, request?: RequestInit) =>
      new URL(url).pathname === path ? firstRead.promise : reads(url, request),
    );
    const sceneRequests = () =>
      mockFetch.mock.calls
        .map(([url]) => new URL(url))
        .filter(
          ({ pathname }) =>
            ["/matches", `/pools/${sportingId}/participants`].includes(
              pathname,
            ) || pathname.endsWith("/standings"),
        );

    // When
    await renderPage(
      kind === "team" ? (
        <TeamScreen teamId={sportingId} />
      ) : (
        <PoolScreen poolId={sportingId} />
      ),
    );
    await layoutSportingPage();
    await screen.findByRole("progressbar", { name: loadingLabel });

    // Then
    expect(
      screen.getByText(
        kind === "team" ? team.team.team.name : pool.pool.pool.name,
      ),
    ).toBeOnTheScreen();
    expect(
      screen.getByRole("tab", { name: initialTab, selected: true }),
    ).toBeOnTheScreen();
    expect(screen.getAllByRole("progressbar")).toHaveLength(1);
    expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
    const requests = sceneRequests();
    expect(requests.map(({ pathname }) => pathname)).toEqual([path]);
    const [request] = requests;
    if (kind === "team") {
      expect(request.searchParams.get("category")).toBe("upcoming");
    }

    // When: the first tab receives a successful empty response.
    const response =
      kind === "team"
        ? await reads(request.href)
        : Response.json({
            poolId: sportingId,
            availability: "available",
            columns: [],
            rows: [],
          });
    await act(async () => firstRead.resolve(response));

    // Then
    expect(await screen.findByText(emptyLabel)).toBeOnTheScreen();
    expect(
      screen.getByRole("tab", { name: initialTab, selected: true }),
    ).toBeOnTheScreen();
    expect(sceneRequests()).toEqual(requests);
  },
);

it.each([
  {
    kind: "pool",
    source: "Classement",
    start: 0,
    destination: 1,
    category: "upcoming",
  },
  {
    kind: "team",
    source: "Pool",
    start: 2,
    destination: 1,
    category: "completed",
  },
] as const)(
  "admits the first $kind $category read only after settling on that tab",
  async ({ kind, source, start, destination, category }) => {
    // Given: the real pager owns selection and HTTP holds the standings and destination calendar.
    const standings = Promise.withResolvers<Response>();
    const calendar = Promise.withResolvers<Response>();
    mockFetch.mockImplementation((url: string, request?: RequestInit) => {
      const { pathname, searchParams } = new URL(url);
      if (pathname.endsWith("/standings")) {
        return standings.promise;
      }
      return pathname === "/matches" &&
        searchParams.get("category") === category
        ? calendar.promise
        : reads(url, request);
    });
    const listRequests = () =>
      mockFetch.mock.calls
        .map(([url]) => new URL(url))
        .filter(({ pathname }) =>
          ["/matches", `/pools/${sportingId}/participants`].includes(pathname),
        );
    await renderPage(
      kind === "pool" ? (
        <PoolScreen poolId={sportingId} />
      ) : (
        <TeamScreen teamId={sportingId} />
      ),
    );
    await layoutSportingPage();
    if (kind === "team") {
      await screen.findByRole("tab", { name: "À venir", selected: true });
      await screen.findByText("Pas de match pour cette sélection");
      await userEvent.press(screen.getByRole("tab", { name: source }));
    }
    await screen.findByRole("progressbar", {
      name: "Chargement du classement",
    });
    expect(
      screen.queryByRole("progressbar", { name: "Chargement des matchs" }),
    ).toBeNull();
    expect(
      screen.getAllByRole("progressbar", {
        name: "Chargement des matchs",
        includeHiddenElements: true,
      }),
    ).toHaveLength(kind === "team" ? 1 : 2);
    const previousRequests = listRequests();
    expect(
      previousRequests.map(({ searchParams }) => searchParams.get("category")),
    ).toEqual(kind === "team" ? ["upcoming"] : []);

    // When: the current table confirms ordinary absence, and a first swipe is canceled.
    await act(async () =>
      standings.resolve(
        Response.json({
          poolId: sportingId,
          availability: "not-published",
          columns: [],
          rows: [],
        }),
      ),
    );
    await screen.findByText("Le classement n’est pas encore publié");
    await scrollNativeTabs((start + destination) / 2);

    // Then: selection stays settled and there is no active or announced read during the gesture.
    expect(
      screen.getByRole("tab", { name: source, selected: true }),
    ).toBeOnTheScreen();
    expect(screen.queryByRole("progressbar")).toBeNull();
    await scrollNativeTabs(start, true);
    expect(listRequests()).toEqual(previousRequests);

    // When: a subsequent gesture settles on the neighboring tab.
    await scrollNativeTabs(destination, true);

    // Then: the actual calendar shows its own progress and sends its first request only now.
    expect(
      await screen.findByRole("progressbar", { name: "Chargement des matchs" }),
    ).toBeOnTheScreen();
    const requests = listRequests().slice(previousRequests.length);
    expect(requests).toHaveLength(1);
    const [request] = requests;
    expect(request.searchParams.get("category")).toBe(category);
    expect(request.searchParams.has("nextDay")).toBe(false);
    await act(async () => calendar.resolve(await reads(request.href)));
    await screen.findByText("Pas de match pour cette sélection");

    // When: the user returns to the standings and revisits the same calendar.
    await scrollNativeTabs(start, true);
    await scrollNativeTabs(destination, true);

    // Then: the retained calendar is visible and no other pane has begun reading.
    expect(
      screen.getByText("Pas de match pour cette sélection"),
    ).toBeOnTheScreen();
    expect(listRequests()).toEqual([...previousRequests, request]);
  },
);

it.each(["team", "pool", "club"] as const)(
  "resumes a paused initial %s read with its scoped feedback",
  async (kind) => {
    // Given: real application providers are ready before a new resource opens offline.
    const page = await renderPage(<Text>Read scope ready</Text>);
    await screen.findByText("Read scope ready");
    await waitFor(() =>
      expect(
        publicClient.getQueryData(getGetApplicationAccessQueryKey()),
      ).toBeDefined(),
    );
    const detail = Promise.withResolvers<Response>();
    const resourcePath = `/${kind}s/${sportingId}`;
    const response = { team, pool, club }[kind];
    const identity = {
      team: team.team.team.name,
      pool: pool.pool.pool.name,
      club: club.club.name,
    }[kind];
    mockFetch
      .mockClear()
      .mockImplementation((url: string, request?: RequestInit) =>
        new URL(url).pathname === resourcePath
          ? detail.promise
          : reads(url, request),
      );
    await act(() => onlineManager.setOnline(false));

    try {
      // When
      await page.rerender(
        {
          team: <TeamScreen teamId={sportingId} />,
          pool: <PoolScreen poolId={sportingId} />,
          club: <ClubScreen clubId={sportingId} />,
        }[kind],
      );
      // Then: the suspended read has neither loading nor a competing useful composition.
      expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
      expect(
        screen.queryByRole("button", { name: "Réessayer" }),
      ).not.toBeOnTheScreen();
      expect(screen.queryByRole("progressbar")).not.toBeOnTheScreen();
      expect(screen.queryByRole("tab")).not.toBeOnTheScreen();
      expect(screen.queryByText(identity)).not.toBeOnTheScreen();
      expect(mockFetch).not.toHaveBeenCalled();

      // When: native Query resumes its first read when connectivity returns.
      await act(() => onlineManager.setOnline(true));
      await screen.findByRole("progressbar");
      await act(async () => detail.resolve(Response.json(response)));
      await layoutSportingPage();

      // Then
      await screen.findByRole("tab", { name: "À venir" });
      expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
      expect(
        mockFetch.mock.calls.filter(
          ([url]) => new URL(url).pathname === resourcePath,
        ),
      ).toHaveLength(1);
      expect(
        mockFetch.mock.calls.some(([, request]) => request?.method === "PUT"),
      ).toBe(false);
    } finally {
      await act(async () => {
        onlineManager.setOnline(true);
        detail.resolve(Response.json(response));
      });
    }
  },
);

it("owns the first member relationship failure with one page Retry", async () => {
  // Given: F05 establishes the holder before the held detail response reveals its composition.
  mockAuth0.hasValidCredentials.mockResolvedValue(true);
  const detail = Promise.withResolvers<TeamDetailResponse>();
  let relationshipFailed = true;
  mockFetch.mockImplementation((url: string, request?: RequestInit) => {
    const path = new URL(url).pathname;
    if (path === `/teams/${sportingId}`) {
      return detail.promise.then((value) => Response.json(value));
    }
    if (path.includes("/team-follows/") && relationshipFailed) {
      return Promise.resolve(Response.json({}, { status: 503 }));
    }
    return reads(url, request);
  });
  const user = userEvent.setup();
  await renderPage(<TeamRoute />);
  await waitFor(() => expect(session.accountId).toBe(account.accountId));

  // When
  await act(async () => detail.resolve(team));
  await layoutSportingPage();
  await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });

  // Then
  expect(screen.queryByText(team.team.team.name)).not.toBeOnTheScreen();
  expect(screen.queryAllByRole("tab")).toHaveLength(0);
  expect(
    screen.queryByRole("button", { name: "Suivre" }),
  ).not.toBeOnTheScreen();
  expect(screen.getAllByRole("button", { name: "Réessayer" })).toHaveLength(1);

  // When
  relationshipFailed = false;
  mockFetch.mockClear();
  await user.press(screen.getByRole("button", { name: "Réessayer" }));

  // Then: the recovery reads the missing relation without replaying a command or optional count.
  await screen.findByRole("button", { name: "Suivre", disabled: false });
  expect(
    mockFetch.mock.calls.some(([, request]) => request?.method === "PUT"),
  ).toBe(false);
  expect(mockFetch.mock.calls.map(([url]) => new URL(url).pathname)).toEqual([
    `/accounts/${account.accountId}/team-follows/${sportingId}`,
  ]);
});

it("starts initial Retry progress only for its explicit gesture while another read is pending", async () => {
  // Given: both native Query owners are real; their controlled responses settle independently.
  mockAuth0.hasValidCredentials.mockResolvedValue(true);
  const detail = Promise.withResolvers<TeamDetailResponse>();
  const calendar = Promise.withResolvers<Response>();
  const retriedRelation = Promise.withResolvers<Response>();
  let relations = 0;
  mockFetch.mockImplementation((url: string, request?: RequestInit) => {
    const path = new URL(url).pathname;
    if (path === `/teams/${sportingId}`) {
      return detail.promise.then((value) => Response.json(value));
    }
    if (path === "/matches") {
      return calendar.promise;
    }
    if (path.includes("/team-follows/")) {
      relations += 1;
      return relations === 1
        ? Promise.resolve(Response.json({}, { status: 503 }))
        : retriedRelation.promise;
    }
    return reads(url, request);
  });
  const calendarRequests = () =>
    mockFetch.mock.calls
      .map(([url]) => new URL(url))
      .filter(({ pathname }) => pathname === "/matches");
  const user = userEvent.setup();
  await renderPage(<TeamRoute />);
  await waitFor(() => expect(session.accountId).toBe(account.accountId));
  await act(async () => detail.resolve(team));
  await layoutSportingPage();
  await waitFor(() => expect(calendarRequests()).toHaveLength(1));
  await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });

  // When: no recovery gesture has happened, although the calendar is still in flight.
  const retry = screen.getByRole("button", { name: "Réessayer" });

  // Then
  expect(retry).not.toBeBusy();
  expect(retry).toBeEnabled();

  // When
  await user.press(retry);

  // Then: the gesture retries only the failed relation while the calendar read continues.
  expect(screen.getByRole("button", { name: "Réessayer" })).toBeBusy();
  await waitFor(() => expect(relations).toBe(2));
  expect(calendarRequests()).toHaveLength(1);
  expect(
    mockFetch.mock.calls.some(([, request]) => request?.method === "PUT"),
  ).toBe(false);
  const [request] = calendarRequests();
  const calendarResponse = await reads(request.href);
  await act(async () => {
    retriedRelation.resolve(Response.json({ following: false }));
    calendar.resolve(calendarResponse);
  });
  await screen.findByRole("button", { name: "Suivre", disabled: false });
});

it("keeps source-unavailable first standings inside their own pool pane", async () => {
  // Given
  let unavailable = true;
  mockFetch.mockImplementation((url: string, request?: RequestInit) =>
    new URL(url).pathname.endsWith("/standings") && unavailable
      ? Promise.resolve(
          Response.json({
            poolId: sportingId,
            availability: "unavailable",
            columns: [],
            rows: [],
          }),
        )
      : reads(url, request),
  );
  const user = userEvent.setup();

  // When
  await renderPage(<PoolScreen poolId={sportingId} />);
  await layoutSportingPage();
  await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });

  // Then
  expect(screen.getByRole("tab", { name: "Classement" })).toBeOnTheScreen();
  expect(screen.getByText(pool.pool.pool.name)).toBeOnTheScreen();
  expect(
    screen.queryByRole("radio", { name: "Afficher en cartes" }),
  ).not.toBeOnTheScreen();

  // When
  unavailable = false;
  await user.press(screen.getByRole("button", { name: "Réessayer" }));

  // Then
  await screen.findByRole("tab", { name: "Classement", selected: true });
  expect(
    await screen.findByText("Le classement n’est pas encore publié"),
  ).toBeOnTheScreen();
});

it.each([
  { kind: "team", entry: "initial" },
  { kind: "team", entry: "retained" },
  { kind: "pool", entry: "retained" },
  { kind: "club", entry: "retained" },
] as const)(
  "keeps a $entry $kind-detail failure at the destination throughout explicit Retry",
  async ({ kind, entry }) => {
    // Given: common detail either has no data or retains an earlier successful read.
    const resourcePath = `/${kind}s/${sportingId}`;
    const response = { team, pool, club }[kind];
    const queryKey = {
      team: getGetTeamQueryKey(sportingId),
      pool: getGetPoolQueryKey(sportingId),
      club: getGetClubQueryKey(sportingId),
    }[kind];
    const identity = {
      team: team.team.team.name,
      pool: pool.pool.pool.name,
      club: club.club.name,
    }[kind];
    let phase = entry === "initial" ? "failed" : "ready";
    const retried = Promise.withResolvers<Response>();
    mockFetch.mockImplementation((url: string, request?: RequestInit) => {
      if (new URL(url).pathname !== resourcePath) {
        return reads(url, request);
      }
      if (phase === "failed") {
        return Promise.resolve(Response.json({}, { status: 503 }));
      }
      return phase === "retry" ? retried.promise : reads(url, request);
    });
    const user = userEvent.setup();
    await renderPage(
      {
        team: <TeamScreen teamId={sportingId} />,
        pool: <PoolScreen poolId={sportingId} />,
        club: <ClubScreen clubId={sportingId} />,
      }[kind],
    );
    if (entry === "retained") {
      await screen.findByText(identity);
      await layoutSportingPage();
      await user.press(screen.getByRole("tab", { name: "Terminés" }));
      await screen.findByText("Pas de match pour cette sélection");
      phase = "failed";
      await act(async () =>
        client.invalidateQueries({
          queryKey,
          exact: true,
        }),
      );
    }
    await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });

    // When
    phase = "retry";
    mockFetch.mockClear();
    await user.press(screen.getByRole("button", { name: "Réessayer" }));

    // Then: only the read action progresses; dependent content stays masked and Back remains usable.
    expect(
      screen.getByRole("alert", { name: "Oups, une erreur est survenue" }),
    ).toBeOnTheScreen();
    expect(screen.getByRole("button", { name: "Réessayer" })).toBeBusy();
    expect(screen.queryByRole("progressbar")).not.toBeOnTheScreen();
    expect(screen.queryByText(identity)).not.toBeOnTheScreen();
    expect(screen.queryAllByRole("tab")).toHaveLength(0);
    expect(
      screen.getByRole("button", { name: "Signaler un problème" }),
    ).toBeOnTheScreen();
    expect(screen.getByRole("button", { name: "Retour" })).toBeEnabled();
    expect(mockFetch.mock.calls.map(([url]) => new URL(url).pathname)).toEqual([
      resourcePath,
    ]);
    if (entry === "retained") {
      expect(client.getQueryData(queryKey)).toEqual(response);
    }

    // When
    await act(async () => retried.resolve(Response.json(response)));

    // Then
    expect(await screen.findByText(identity)).toBeOnTheScreen();
    if (entry === "retained") {
      expect(
        screen.getByRole("tab", { name: "Terminés", selected: true }),
      ).toBeOnTheScreen();
    }
    expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
  },
);

it("admits a prefilled first table while its one scene-owned reread is pending", async () => {
  // Given: an earlier resource supplies the same real private QueryClient.
  const page = await renderPage(<ClubScreen clubId={sportingId} />);
  await screen.findByText(club.club.name);
  const cached = {
    poolId: sportingId,
    availability: "not-published",
    columns: [],
    rows: [],
  };
  await act(async () =>
    client.setQueryData(getGetPoolStandingsQueryKey(sportingId), cached),
  );
  const current = Promise.withResolvers<Response>();
  mockFetch
    .mockClear()
    .mockImplementation((url: string, request?: RequestInit) =>
      new URL(url).pathname.endsWith("/standings")
        ? current.promise
        : reads(url, request),
    );

  // When
  await page.rerender(<PoolScreen poolId={sportingId} />);
  await screen.findByRole("tab", { name: "Classement" });
  await layoutNativeTabs();

  // Then
  expect(screen.getByText(pool.pool.pool.name)).toBeOnTheScreen();
  expect(
    screen.queryByRole("progressbar", { name: "Chargement de la poule" }),
  ).not.toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.filter(([url]) =>
      new URL(url).pathname.endsWith("/standings"),
    ),
  ).toHaveLength(1);
  await act(async () => current.resolve(Response.json(cached)));
});

it("admits a guest with an unavailable optional count without a private relation read", async () => {
  // Given
  mockFetch.mockImplementation((url: string, request?: RequestInit) =>
    new URL(url).pathname.endsWith("/follower-count")
      ? Promise.resolve(Response.json({}, { status: 503 }))
      : reads(url, request),
  );

  // When
  await renderPage(<TeamRoute />);
  await layoutSportingPage();
  await screen.findByRole("button", { name: "Suivre", disabled: false });
  await layoutNativeTabs();

  // Then
  expect(screen.getByRole("tab", { name: "À venir" })).toBeOnTheScreen();
  expect(
    await screen.findByLabelText("Nombre d’abonnés indisponible"),
  ).toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.some(([url]) =>
      new URL(url).pathname.includes("/team-follows/"),
    ),
  ).toBe(false);
});

it("keeps admitted identity and Follow while a newly visited calendar fails and recovers", async () => {
  // Given
  mockAuth0.hasValidCredentials.mockResolvedValue(true);
  let completedFailed = true;
  mockFetch.mockImplementation((url: string, request?: RequestInit) => {
    const { pathname, searchParams } = new URL(url);
    return pathname === "/matches" &&
      searchParams.get("category") === "completed" &&
      completedFailed
      ? Promise.resolve(Response.json({}, { status: 503 }))
      : reads(url, request);
  });
  const user = userEvent.setup();
  await renderPage(<TeamRoute />);
  await waitFor(() => expect(session.accountId).toBe(account.accountId));
  await layoutSportingPage();
  await screen.findByRole("button", { name: "Suivre", disabled: false });
  await layoutNativeTabs();

  // When
  await user.press(screen.getByRole("tab", { name: "Terminés" }));
  await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });

  // Then
  expect(screen.getByText(team.team.team.name)).toBeOnTheScreen();
  expect(screen.getAllByRole("button", { name: "Suivre" })).toHaveLength(1);
  expect(
    screen.getByRole("tab", { name: "Terminés", selected: true }),
  ).toBeOnTheScreen();

  // When
  completedFailed = false;
  await user.press(screen.getByRole("button", { name: "Réessayer" }));

  // Then
  expect(
    await screen.findByText("Pas de match pour cette sélection"),
  ).toBeOnTheScreen();
  expect(
    screen.getByRole("tab", { name: "Terminés", selected: true }),
  ).toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.some(([, request]) => request?.method === "PUT"),
  ).toBe(false);
});

it.each(["club", "team", "pool"] as const)(
  "opens the actual F02 presentation entry for the exact %s and withdraws a revoked grant",
  async (kind) => {
    // Given: actual F05 profile, F12 capability and F02 entry; only SDK and HTTP are controlled.
    mockAuth0.hasValidCredentials.mockResolvedValue(true);
    account = accountResponse({
      permissions: { ...account.permissions, manageSportingPresentation: true },
    });
    const user = userEvent.setup();
    const editLabel = {
      team: "Modifier l’équipe",
      club: "Modifier le club",
      pool: "Modifier la poule",
    }[kind];
    mockRouting = true;
    await renderPage(
      {
        club: <ClubScreen clubId={sportingId} />,
        team: <TeamScreen teamId={sportingId} />,
        pool: <PoolScreen poolId={sportingId} />,
      }[kind],
      "editor",
    );
    // F05 replaces the guest lifetime during restoration; measure the current authenticated pager.
    await waitFor(() => expect(session.accountId).toBe(account.accountId));
    await layoutSportingPage();
    await screen.findByRole("tab", { name: "À venir" });
    expect(screen.getByTestId("native-tabs-pager")).toBeOnTheScreen();

    // When
    await user.press(await screen.findByRole("button", { name: editLabel }));

    // Then
    expect(
      await screen.findByLabelText("Nom complet personnalisé"),
    ).toHaveDisplayValue("Presented name");
    expect(screen).toHavePathname(
      `/administration/presentation/${kind}/${sportingId}`,
    );
    expect(
      mockFetch.mock.calls.some(
        ([url]) =>
          new URL(url).pathname ===
          `/administration/${kind}s/${sportingId}/presentation`,
      ),
    ).toBe(true);
    expect(
      screen.queryByRole("link", { name: /Modifier.*(score|match)/i }),
    ).not.toBeOnTheScreen();

    // When: the current account read removes the grant while the public page remains mounted.
    await act(async () => router.back());
    // Router remounts the public page; settle its native pager before checking the fixed-header action.
    await layoutNativeTabs();
    await screen.findByRole("button", { name: editLabel });
    account = accountResponse();
    await act(async () =>
      client.refetchQueries({ queryKey: ["/accounts/me"], exact: true }),
    );

    // Then
    await waitFor(() =>
      expect(
        screen.queryByRole("button", { name: editLabel }),
      ).not.toBeOnTheScreen(),
    );
    expect(
      screen.getByRole("button", { name: "Signaler un problème" }),
    ).toBeOnTheScreen();
  },
);

it.each(["team", "pool"] as const)(
  "uses one real %s follow/count region across tabs and submits through F06",
  async (kind) => {
    // Given
    mockAuth0.hasValidCredentials.mockResolvedValue(true);
    const user = userEvent.setup();
    const otherTab = kind === "team" ? "Terminés" : "À venir";
    await renderPage(kind === "team" ? <TeamRoute /> : <PoolRoute />);
    // The native layout belongs to the restored principal, not the retired guest subtree.
    await waitFor(() => expect(session.accountId).toBe(account.accountId));
    await layoutSportingPage();
    await screen.findByRole("tab", { name: "À venir" });
    expect(screen.getByTestId("native-tabs-pager")).toBeOnTheScreen();
    await screen.findByRole("button", { name: "Suivre", disabled: false });

    // When
    await user.press(screen.getByRole("tab", { name: otherTab }));
    await user.press(screen.getByRole("button", { name: "Suivre" }));

    // Then
    await screen.findByRole("button", { name: "Suivi", busy: false });
    expect(screen.getAllByRole("button", { name: "Suivi" })).toHaveLength(1);
    expect(await screen.findByLabelText("8 abonnés")).toBeOnTheScreen();
    const writes = mockFetch.mock.calls.filter(
      ([, request]) => request?.method === "PUT",
    );
    expect(writes).toHaveLength(1);
    expect(new URL(writes[0][0]).pathname).toBe(
      `/accounts/${account.accountId}/${kind}-follows/${sportingId}`,
    );
    expect(JSON.parse(writes[0][1].body)).toEqual({ following: true });
    expect(new Headers(writes[0][1].headers).get("Authorization")).toBe(
      "Bearer test-access-token",
    );
    expect(
      screen.getByRole("tab", { name: otherTab, selected: true }),
    ).toBeOnTheScreen();
  },
);

it("keeps public team/count available while credential restoration is unresolved", async () => {
  // Given
  const credentials = Promise.withResolvers<boolean>();
  mockAuth0.hasValidCredentials.mockReturnValue(credentials.promise);

  // When
  await renderPage(<TeamRoute />);
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "À venir" });

  // Then
  expect(await screen.findByText(team.team.team.name)).toBeOnTheScreen();
  expect(await screen.findByLabelText("7 abonnés")).toBeOnTheScreen();
  expect(mockAuth0.getCredentials).not.toHaveBeenCalled();
  expect(
    mockFetch.mock.calls.some(([url]) => String(url).includes("/accounts/")),
  ).toBe(false);
  expect(
    screen.queryByRole("button", { name: "Modifier l’équipe" }),
  ).not.toBeOnTheScreen();
  await act(async () => credentials.resolve(false));
});

it("retires authorized editing on sign-out while keeping guest follow and public consultation", async () => {
  // Given
  mockAuth0.hasValidCredentials.mockResolvedValue(true);
  account = accountResponse({
    permissions: { ...account.permissions, manageSportingPresentation: true },
  });
  const user = userEvent.setup();
  await renderPage(<TeamRoute />);
  await waitFor(() => expect(session.accountId).toBe(account.accountId));
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "À venir" });
  await screen.findByRole("button", { name: "Modifier l’équipe" });

  // When
  await act(async () => session.signOut());
  await layoutSportingPage();
  await screen.findByRole("button", { name: "Suivre", disabled: false });
  await user.press(screen.getByRole("button", { name: "Suivre" }));

  // Then
  expect(
    screen.queryByRole("button", { name: "Modifier l’équipe" }),
  ).not.toBeOnTheScreen();
  expect(screen.getByText(team.team.team.name)).toBeOnTheScreen();
  expect(mockPush).toHaveBeenCalledWith({
    pathname: "/sign-in-invitation",
    params: { reason: "follow" },
  });
  expect(
    mockFetch.mock.calls.some(([, request]) => request?.method === "PUT"),
  ).toBe(false);
});

it.each([false, true])(
  "opens the F08 first-proposal entry with authenticated=%s",
  async (authenticated) => {
    // Given
    mockAuth0.hasValidCredentials.mockResolvedValue(authenticated);
    const user = userEvent.setup();
    await renderPage(<MatchScreen matchId={sportingId} />);

    // When
    await user.press(
      await screen.findByRole("button", { name: "Proposer un lien" }),
    );

    // Then
    expect(mockPush).toHaveBeenCalledWith(
      authenticated
        ? {
            pathname: "/matches/[matchId]/contribution",
            params: { matchId: sportingId },
          }
        : {
            pathname: "/sign-in-invitation",
            params: { reason: "contribution" },
          },
    );
    expect(
      mockFetch.mock.calls.some(([, request]) => request?.method === "POST"),
    ).toBe(false);
  },
);

it.each(["guest", "other", "owner"] as const)(
  "keeps F08 exact-version reporting and ownership for %s",
  async (viewer) => {
    // Given

    /** Keeps guest invitation, ownership and exact-version reporting expectations explicit. */
    function expectedReportDestination() {
      if (viewer === "guest") {
        return {
          pathname: "/sign-in-invitation",
          params: { reason: "stream-report" },
        };
      }
      if (viewer === "owner") {
        return {
          pathname: "/matches/[matchId]/contributions",
          params: { matchId: sportingId },
        };
      }
      return {
        pathname: "/matches/[matchId]/report-contribution",
        params: {
          matchId: sportingId,
          contributionId,
          contributionUrl: url,
        },
      };
    }

    const contributionId = "00000000-0000-4000-8000-000000000099";
    const url = "https://youtu.be/sporting-fixture";
    match = { ...match, streamUrl: url, streamContributionId: contributionId };
    mockAuth0.hasValidCredentials.mockResolvedValue(viewer !== "guest");
    if (viewer === "owner") {
      contributions = ownContributions({
        proposalCount: 1,
        activeContribution: {
          id: contributionId,
          url,
          platform: "youtube",
          state: "active",
          submittedAt: "2026-10-01T10:00:00Z",
          canWithdraw: true,
        },
      });
    }
    const user = userEvent.setup();
    await renderPage(<MatchScreen matchId={sportingId} />);

    // When
    await user.press(
      await screen.findByRole("button", {
        name: viewer === "owner" ? "Modifier le lien" : "Signaler le lien",
      }),
    );

    // Then
    expect(mockPush).toHaveBeenCalledWith(expectedReportDestination());
    if (viewer === "owner") {
      expect(
        screen.queryByRole("button", { name: "Signaler le lien" }),
      ).not.toBeOnTheScreen();
    }
    expect(
      screen.getByRole("button", { name: "Signaler un problème" }),
    ).toBeOnTheScreen();
  },
);

/** Measures the real mounted pager even while its first useful composition is inaccessible. */
async function layoutSportingPage() {
  await screen.findAllByRole("tab", { includeHiddenElements: true });
  await layoutNativeTabs();
}

/** Supplies the actual application owners above real editor routes without unrelated root SDKs. */
function renderPage(content: ReactElement, route?: "editor" | "club-season") {
  const options = {
    wrapper: ({ children }: Readonly<QueryFixtureProps>) => (
      <GestureHandlerRootView>
        <SafeAreaProvider
          initialMetrics={{
            frame: { x: 0, y: 0, width: 390, height: 844 },
            insets: { top: 0, right: 0, bottom: 0, left: 0 },
          }}
        >
          <QueryClientProvider client={publicClient}>
            <ThemeProvider>
              <ActionFeedbackProvider scopeKey="test">
                <ApplicationAccessProvider>
                  <AccountSessionProvider>
                    <PrivateQueries>
                      <AdvertisingProviders>{children}</AdvertisingProviders>
                    </PrivateQueries>
                  </AccountSessionProvider>
                </ApplicationAccessProvider>
              </ActionFeedbackProvider>
            </ThemeProvider>
          </QueryClientProvider>
        </SafeAreaProvider>
      </GestureHandlerRootView>
    ),
  };
  if (route === "club-season") {
    mockRouting = true;
    return renderRouter(
      {
        _layout: () => (
          <ClubSeasonProvider>
            <Stack>
              <Stack.Screen
                name="(sheets)/club-season"
                options={sheetScreenOptions}
              />
            </Stack>
          </ClubSeasonProvider>
        ),
        index: () => content,
        "(sheets)/club-season": ClubSeasonRoute,
      },
      options,
    );
  }
  return route === "editor"
    ? renderRouter(
        {
          index: () => content,
          "administration/presentation/[kind]/[id]": PresentationRoute,
        },
        options,
      )
    : render(content, options);
}

it.each(["club", "team", "pool", "match"] as const)(
  "keeps support available after a failed %s detail read",
  async (kind) => {
    // Given
    mockFetch.mockImplementation((url: string) =>
      String(url).endsWith("/application-access")
        ? Promise.resolve(Response.json(applicationAccessResponse()))
        : Promise.resolve(
            Response.json(
              {
                type: "urn:blockout:problem:not-found",
                title: "Not found",
                status: 404,
              },
              { status: 404 },
            ),
          ),
    );
    const page = {
      club: <ClubScreen clubId={sportingId} />,
      team: <TeamScreen teamId={sportingId} />,
      pool: <PoolScreen poolId={sportingId} />,
      match: <MatchScreen matchId={sportingId} />,
    }[kind];
    await renderPage(page);
    await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });
    const user = userEvent.setup();

    // When
    await user.press(
      await screen.findByRole("button", { name: "Signaler un problème" }),
    );

    // Then
    expect(mockPush).toHaveBeenCalledWith({
      pathname: "/support",
      params: { originScreen: kind, targetType: kind, targetId: sportingId },
    });
    const { originScreen, targetType, targetId } =
      mockPush.mock.calls[0][0].params;
    expect(
      supportContext({ screen: originScreen, targetType, targetId }),
    ).toEqual({
      screen: { club: "Club", team: "Équipe", pool: "Poule", match: "Match" }[
        kind
      ],
      action: "Consultation de la cible",
      target: { type: kind, id: sportingId },
    });
  },
);

it("shares the newest/selected club season between teams and both calendar entries", async () => {
  // Given: a classified team in the club's current season.
  team.team.classification = {
    division: {
      id: "00000000-0000-4000-8000-000000000013",
      name: "Prénationale",
      color: "#C74750",
      gradient: null,
    },
    gender: "female",
    format: "6x6",
  };
  const user = userEvent.setup();
  await renderPage(<ClubScreen clubId={sportingId} />, "club-season");
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "Infos", selected: true });
  await screen.findByText(club.club.name);

  // When
  await user.press(screen.getByRole("tab", { name: "Équipes" }));

  // Then: the link announces all visible classification for that team.
  expect(
    await screen.findByRole("link", {
      name: "Équipe des Deux Rives, Prénationale, Féminin, 6 × 6",
    }),
  ).toBeOnTheScreen();
  const selector = screen.getByRole("button", {
    name: "Saison du club",
  });
  expect(selector).toHaveAccessibilityValue({ text: season.label });

  // When
  await user.press(selector);

  // Then
  expect(screen).toHavePathname("/club-season");
  expect(screen.getByRole("header", { name: "Saison du club" })).toBeVisible();
  expect(
    screen.getByRole("radio", { name: season.label, checked: true }),
  ).toBeOnTheScreen();

  // When
  await user.press(
    screen.getByRole("radio", { name: olderSeason.label, checked: false }),
  );
  await layoutNativeTabs();
  await user.press(screen.getByRole("tab", { name: "À venir" }));

  // Then
  expect(
    screen.getByRole("button", { name: "Saison du club" }),
  ).toHaveAccessibilityValue({ text: olderSeason.label });
  await screen.findByText("Pas de match pour cette sélection");
  // When
  await user.press(screen.getByRole("tab", { name: "Terminés" }));
  // Then
  await waitFor(() =>
    expect(
      mockFetch.mock.calls
        .map(([url]) => new URL(url))
        .filter((url) => url.pathname === "/matches")
        .map((url) => [
          url.searchParams.get("seasonId"),
          url.searchParams.get("category"),
        ]),
    ).toEqual([
      [olderSeason.id, "upcoming"],
      [olderSeason.id, "completed"],
    ]),
  );
  expect(
    mockFetch.mock.calls.some(([url]) =>
      String(url).includes(`seasonId=${olderSeason.id}`),
    ),
  ).toBe(true);
});

it("replaces the club's native scroll context on season change while retaining its selected category", async () => {
  // Given: a visited calendar belongs to the original season and its native pager.
  const user = userEvent.setup();
  await renderPage(<ClubScreen clubId={sportingId} />, "club-season");
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "À venir" });
  await user.press(screen.getByRole("tab", { name: "Terminés" }));
  await screen.findByText("Pas de match pour cette sélection");
  const originalPager = screen.getByTestId("native-tabs-pager");

  // When: opening choices does not change the season or dispose its scroll context.
  await user.press(screen.getByRole("button", { name: "Saison du club" }));

  // Then: closing the sheet leaves its originating pager and category in place.
  expect(screen).toHavePathname("/club-season");
  await user.press(screen.getByRole("button", { name: "Fermer" }));
  expect(screen).toHavePathname("/");
  expect(originalPager).toBeOnTheScreen();
  expect(
    screen.getByRole("tab", { name: "Terminés", selected: true }),
  ).toBeVisible();

  // When: applying another season starts a new native context, not a restoration of the old offset.
  await user.press(screen.getByRole("button", { name: "Saison du club" }));
  await user.press(screen.getByRole("radio", { name: olderSeason.label }));
  expect(screen).toHavePathname("/");
  await layoutNativeTabs();

  // Then: native pager disposal is observed at its host boundary; shared scene ownership remains real.
  expect(originalPager).not.toBeOnTheScreen();
  expect(
    screen.getByRole("tab", { name: "Terminés", selected: true }),
  ).toBeOnTheScreen();
  await screen.findByText("Pas de match pour cette sélection");
  expect(
    mockFetch.mock.calls.filter(
      ([url]) => new URL(url).pathname === `/clubs/${sportingId}`,
    ),
  ).toHaveLength(1);
  expect(
    mockFetch.mock.calls
      .map(([url]) => new URL(url))
      .filter((url) => url.pathname === "/matches")
      .map((url) => [
        url.searchParams.get("seasonId"),
        url.searchParams.get("category"),
      ]),
  ).toEqual([
    [season.id, "completed"],
    [olderSeason.id, "completed"],
  ]);
});

it("retries a failed club read from the open season sheet without replacing the club selection", async () => {
  // Given: the existing Club visit owns the read, and its season sheet is open.
  const user = userEvent.setup();
  await renderPage(<ClubScreen clubId={sportingId} />, "club-season");
  await layoutSportingPage();
  await user.press(await screen.findByRole("tab", { name: "Équipes" }));
  await user.press(
    await screen.findByRole("button", { name: "Saison du club" }),
  );
  const clubKey = getGetClubQueryKey(sportingId);
  mockFetch.mockRejectedValue(new TypeError("offline"));

  // When: the shared Club read fails and the user retries inside the sheet.
  await act(async () => {
    await client.refetchQueries({ queryKey: clubKey, exact: true });
  });
  const retry = await screen.findByRole("button", { name: "Réessayer" });
  expect(
    screen.queryByRole("radio", { name: season.label }),
  ).not.toBeOnTheScreen();
  const recovery = Promise.withResolvers<Response>();
  mockFetch.mockImplementation((url) =>
    new URL(url).pathname === `/clubs/${sportingId}`
      ? recovery.promise
      : reads(url),
  );
  await user.press(retry);
  try {
    expect(
      await screen.findByRole("button", { name: "Réessayer", busy: true }),
    ).toBeDisabled();
  } finally {
    await act(async () => recovery.resolve(Response.json(club)));
  }

  // Then: the same sheet restores its previous selection after just one Club recovery read.
  expect(screen).toHavePathname("/club-season");
  expect(
    await screen.findByRole("radio", { name: season.label, checked: true }),
  ).toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.filter(
      ([url]) => new URL(url).pathname === `/clubs/${sportingId}`,
    ),
  ).toHaveLength(3);
});

it("retains a valid season through failed retrieval and falls back only after successful disappearance", async () => {
  // Given
  const user = userEvent.setup();
  await renderPage(<ClubScreen clubId={sportingId} />, "club-season");
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "À venir" });
  await screen.findByText(club.club.name);
  await user.press(screen.getByRole("tab", { name: "Équipes" }));
  await user.press(screen.getByRole("button", { name: "Saison du club" }));
  await user.press(screen.getByRole("radio", { name: olderSeason.label }));
  await layoutNativeTabs();
  const selectedPager = screen.getByTestId("native-tabs-pager");
  mockFetch.mockRejectedValue(new TypeError("offline"));

  // When
  await act(async () => {
    await client.refetchQueries({
      queryKey: getGetClubQueryKey(sportingId),
      exact: true,
    });
  });

  // Then: required-read failure masks the control without discarding its selected season.
  await screen.findByRole("alert");
  expect(
    screen.queryByRole("button", { name: "Saison du club" }),
  ).not.toBeOnTheScreen();

  // When: the same authorized detail recovers through its card.
  mockFetch.mockImplementation(reads);
  await user.press(screen.getByRole("button", { name: "Réessayer" }));

  // Then
  expect(
    await screen.findByRole("button", { name: "Saison du club" }),
  ).toHaveAccessibilityValue({ text: olderSeason.label });
  expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
  club = { ...club, seasons: [season] };
  mockFetch.mockImplementation(reads);
  // When
  await act(async () => {
    await client.refetchQueries({
      queryKey: getGetClubQueryKey(sportingId),
      exact: true,
    });
  });
  // The accepted fallback replaces the old season's native container before its new layout arrives.
  await waitFor(() => expect(selectedPager).not.toBeOnTheScreen());
  await layoutNativeTabs();
  // Then
  await waitFor(() =>
    expect(
      screen.getByRole("button", { name: "Saison du club" }),
    ).toHaveAccessibilityValue({ text: season.label }),
  );
});

it.each(["empty", "populated"] as const)(
  "keeps the selected %s season after a former teams request completes late",
  async (currentState) => {
    // Given: generated reads and the screen stay real; only HTTP completion is controlled.
    const formerTeams = Promise.withResolvers<Response>();
    mockFetch.mockImplementation((url: string) => {
      const parsed = new URL(url);
      if (parsed.pathname === `/clubs/${sportingId}/teams`) {
        if (parsed.searchParams.get("seasonId") === season.id) {
          return formerTeams.promise;
        }
        if (currentState === "empty") {
          return Promise.resolve(
            Response.json({ seasonId: olderSeason.id, items: [] }),
          );
        }
      }
      return reads(url);
    });
    const user = userEvent.setup();
    await renderPage(<ClubScreen clubId={sportingId} />, "club-season");
    await layoutSportingPage();
    await screen.findByRole("tab", { name: "À venir" });
    await screen.findByText(club.club.name);
    await user.press(screen.getByRole("tab", { name: "Équipes" }));
    await screen.findByRole("progressbar", {
      name: "Chargement des équipes du club",
    });

    // When
    await user.press(screen.getByRole("button", { name: "Saison du club" }));
    await user.press(screen.getByRole("radio", { name: olderSeason.label }));
    await layoutNativeTabs();
    const currentContent =
      currentState === "empty"
        ? "Pas d’équipe à afficher cette saison"
        : team.team.team.name;
    await screen.findByText(currentContent);
    await act(async () =>
      formerTeams.resolve(
        Response.json({
          seasonId: season.id,
          items: [
            { ...team.team, team: { id: secondPoolId, name: "Obsolete team" } },
          ],
        }),
      ),
    );

    // Then
    expect(screen.queryByText("Obsolete team")).not.toBeOnTheScreen();
    expect(
      screen.getByRole("button", { name: "Saison du club" }),
    ).toHaveAccessibilityValue({ text: olderSeason.label });
    if (currentState === "populated") {
      expect(
        screen.getByRole("link", { name: currentContent }),
      ).toBeOnTheScreen();
    } else {
      expect(screen.getByText(currentContent)).toBeOnTheScreen();
    }
  },
);

it("keeps the selected participation and permits selecting its former index after a team refetch inserts a phase", async () => {
  // Given: the page uses real Query and PagedTabs with controlled HTTP and native events.
  const user = userEvent.setup();
  team.participations = team.participations.map((entry, index) => ({
    ...entry,
    pool: { ...entry.pool, name: index === 0 ? "Phase A" : "Phase B" },
  }));
  await renderPage(<TeamScreen teamId={sportingId} />);
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "À venir" });
  await user.press(screen.getByRole("tab", { name: /Phase B/ }));

  // When: B stays selected while a new phase moves B and A to different native page indices.
  team = {
    ...team,
    participations: [
      {
        ...team.participations[0],
        pool: { id: "00000000-0000-4000-8000-000000000013", name: "Phase X" },
      },
      ...team.participations,
    ],
  };
  await act(async () => {
    await client.refetchQueries({
      predicate: (query) => query.queryKey.includes(`/teams/${sportingId}`),
    });
  });
  await screen.findByRole("tab", { name: /Phase X/ });

  // Then: the same identity stays selected and the page now occupying B's former index remains selectable.
  expect(
    screen.getByRole("tab", { name: /Phase B/, selected: true }),
  ).toBeOnTheScreen();
  await user.press(screen.getByRole("tab", { name: /Phase A/ }));
  expect(
    screen.getByRole("tab", { name: /Phase A/, selected: true }),
  ).toBeOnTheScreen();
});

it("keeps a clubless professional team and one follow action across distinct phase tabs", async () => {
  // Given
  const user = userEvent.setup();
  await renderPage(<TeamRoute />);
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "À venir" });

  // When
  await user.press(
    await screen.findByRole("tab", { name: "Pool - Phase finale" }),
  );
  await user.press(screen.getByRole("button", { name: "Suivre" }));

  // Then
  expect(
    screen.getByRole("link", { name: "Pool - Phase finale" }),
  ).toBeOnTheScreen();
  expect(screen.getAllByRole("button", { name: "Suivre" })).toHaveLength(1);
  expect(screen.getByLabelText("7 abonnés")).toBeOnTheScreen();
  expect(mockPush).toHaveBeenCalledWith({
    pathname: "/sign-in-invitation",
    params: { reason: "follow" },
  });
  expect(screen.queryByRole("link", { name: "Le club" })).not.toBeOnTheScreen();
  expect(screen.getByRole("tab", { name: "À venir" })).toBeOnTheScreen();
  expect(screen.getByRole("tab", { name: "Terminés" })).toBeOnTheScreen();
});

it("opens exact club and long participation identities without substituting a namesake", async () => {
  // Given
  const initialTitle =
    "Championnat interdépartemental de la Vallée et des Montagnes \u00B7 Poule A \u00B7 Phase initiale";
  const finalTitle =
    "Championnat interdépartemental de la Vallée et des Montagnes \u00B7 Poule A \u00B7 Phase finale";
  team = {
    ...team,
    team: { ...team.team, club: club.club },
    participations: team.participations.map((entry) => ({
      ...entry,
      pool: {
        ...entry.pool,
        name: entry.pool.id === secondPoolId ? finalTitle : initialTitle,
      },
      phaseName:
        entry.pool.id === secondPoolId ? "Phase finale" : "Phase initiale",
      competitionName: "Unnecessary competition subtitle",
    })),
  };
  const user = userEvent.setup();
  await renderPage(<TeamScreen teamId={sportingId} />);
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "À venir" });

  // When
  await user.press(
    await screen.findByRole("link", {
      name: "Le club",
    }),
  );
  await user.press(screen.getByRole("tab", { name: initialTitle }));
  const initialLink = screen.getByRole("link", { name: initialTitle });
  expect(within(initialLink).getByText(initialTitle)).toBeOnTheScreen();
  await user.press(initialLink);
  await user.press(screen.getByRole("tab", { name: finalTitle }));
  const poolLink = screen.getByRole("link", { name: finalTitle });
  expect(within(poolLink).getByText(finalTitle)).toBeOnTheScreen();
  expect(
    within(poolLink).getByRole("image", {
      name: `Logo absent : ${finalTitle}`,
    }),
  ).toBeOnTheScreen();
  expect(
    screen.queryByText("Unnecessary competition subtitle"),
  ).not.toBeOnTheScreen();
  await user.press(poolLink);

  // Then
  expect(mockPush).toHaveBeenCalledWith({
    pathname: "/clubs/[clubId]",
    params: { clubId: sportingId },
  });
  expect(mockPush).toHaveBeenCalledWith({
    pathname: "/pools/[poolId]",
    params: { poolId: sportingId },
  });
  expect(mockPush).toHaveBeenCalledWith({
    pathname: "/pools/[poolId]",
    params: { poolId: secondPoolId },
  });
});

it("keeps the pool season and phase independent of later standings and map content", async () => {
  // Given
  pool = { pool: { ...pool.pool, phaseName: "Qualification" } };
  const user = userEvent.setup();
  const transport = mockFetch.getMockImplementation();
  if (!transport) {
    throw new Error("Synthetic HTTP implementation is required");
  }
  mockFetch.mockImplementation((url, request) =>
    new URL(url).pathname.endsWith("/participants")
      ? Promise.resolve(Response.json({ poolId: sportingId, items: [] }))
      : transport(url, request),
  );
  await renderPage(<PoolScreen poolId={sportingId} />);
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "Carte" });

  // When: the adjacent map enters a swipe that returns to the completed calendar.
  await user.press(screen.getByRole("tab", { name: "Terminés" }));
  await scrollNativeTabs(2.5);

  // Then: only the decorative loading surface mounts before the map is selected.
  expect(
    screen.getByRole("progressbar", {
      name: "Chargement des participants",
      includeHiddenElements: true,
    }),
  ).toBeOnTheScreen();
  expect(
    screen.queryByRole("progressbar", { name: "Chargement des participants" }),
  ).toBeNull();
  expect(
    screen.queryByTestId("native-map-boundary", {
      includeHiddenElements: true,
    }),
  ).toBeNull();
  await scrollNativeTabs(2, true);
  expect(
    mockFetch.mock.calls.some(([url]) =>
      new URL(url).pathname.endsWith("/participants"),
    ),
  ).toBe(false);

  // When
  await user.press(screen.getByRole("tab", { name: "Carte" }));

  // Then
  expect(screen.getByText("Qualification")).toBeOnTheScreen();
  expect(screen.getByText(season.label)).toBeOnTheScreen();
  expect(
    await screen.findByRole("header", {
      name: "Pas de lieu à afficher",
    }),
  ).toBeOnTheScreen();
  expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
});

it.each(["Équipes", "À venir", "Terminés"])(
  "shows one accepted no-season state in Club %s and refreshes only its club metadata",
  async (label) => {
    // Given: the accepted club has no available season; its Info content remains usable.
    club = { ...club, seasons: [] };
    const user = userEvent.setup();
    await renderPage(<ClubScreen clubId={sportingId} />);
    await layoutSportingPage();
    await screen.findByRole("tab", { name: "À venir" });
    await screen.findByText("Coordonnées");
    mockFetch.mockClear();

    // When
    await user.press(screen.getByRole("tab", { name: label }));

    // Then: one successful empty state replaces an unavailable seasonal collection.
    expect(
      await screen.findByRole("header", { name: "Pas de saison à afficher" }),
    ).toBeOnTheScreen();
    expect(screen.getAllByText("Pas de saison à afficher")).toHaveLength(1);
    expect(screen.queryByRole("button", { name: "Réessayer" })).toBeNull();
    expect(mockFetch).not.toHaveBeenCalled();

    expect(screen.queryByLabelText("Actualiser les données")).toBeNull();

    // When: the accepted empty club is explicitly refreshed through its card.
    await user.press(screen.getByRole("button", { name: "Actualiser" }));

    // Then: no Teams or calendar request can be made without a season.
    await waitFor(() => expect(mockFetch).toHaveBeenCalledTimes(1));
    expect(new URL(String(mockFetch.mock.calls[0][0])).pathname).toBe(
      `/clubs/${sportingId}`,
    );
    await waitFor(() =>
      expect(screen.getByRole("button", { name: "Actualiser" })).not.toBeBusy(),
    );
    expect(screen.getByText("Pas de saison à afficher")).toBeOnTheScreen();

    // When
    await user.press(screen.getByRole("tab", { name: "Infos" }));

    // Then
    expect(await screen.findByText("Coordonnées")).toBeOnTheScreen();
    expect(
      screen.getByRole("header", { name: "Localisation" }),
    ).toBeOnTheScreen();
    expect(
      screen.queryByText("Pas de saison à afficher"),
    ).not.toBeOnTheScreen();
    expect(mockFetch).toHaveBeenCalledTimes(1);
  },
);

it.each([404, 503])(
  "presents unavailable and failed initial reads with opaque copy (%s)",
  async (status) => {
    // Given
    mockFetch.mockImplementation((url: string) =>
      url.includes("/teams/")
        ? Promise.resolve(
            Response.json(
              { type: "about:blank", title: "Unavailable", status },
              { status },
            ),
          )
        : reads(url),
    );
    await renderPage(<TeamScreen teamId={sportingId} />);

    // When
    const error = await screen.findByRole("alert");

    // Then
    expect(error).toHaveTextContent("Oups, une erreur est survenue");
    expect(screen.queryByText(team.team.team.name)).not.toBeOnTheScreen();
    expect(screen.queryByLabelText("Actualiser les données")).toBeNull();
  },
);

it.each([true, false])(
  "keeps public Match facts accessible while the delayed private read resolves canSubmit=%s",
  async (canSubmit) => {
    // Given
    mockAuth0.hasValidCredentials.mockResolvedValue(true);
    match.match.result = {
      state: "provisional",
      homeSets: 1,
      awaySets: 0,
      observedAt: "2026-10-25T13:00:00Z",
    };
    contributions = ownContributions({
      eligibility: { canSubmit, requiresApproval: false },
    });
    const publicRead = Promise.withResolvers<void>();
    const privateRead = Promise.withResolvers<void>();
    const readEligibility = jest.fn(() => privateRead.promise);
    mockFetch.mockImplementation(async (url: string, request?: RequestInit) => {
      const path = new URL(url).pathname;
      if (path === `/matches/${sportingId}`) {
        await publicRead.promise;
      }
      if (path.endsWith("/stream-contributions")) {
        await readEligibility();
      }
      return reads(url, request);
    });
    await renderPage(<MatchScreen matchId={sportingId} />);
    await screen.findByRole("progressbar", { name: "Chargement du match" });
    await waitFor(() => expect(session.accountId).toBe(account.accountId));

    // When the public response arrives, Query must wait for connectivity to start eligibility.
    await act(async () => {
      onlineManager.setOnline(false);
      publicRead.resolve();
    });

    // Then
    await screen.findByRole("header", { name: "Informations" });
    expect(readEligibility).not.toHaveBeenCalled();
    expect(screen.getByRole("link", { name: "Pool" })).toBeOnTheScreen();
    expect(screen.getByRole("header", { name: "Score" })).toBeOnTheScreen();
    expect(
      screen.queryByRole("button", { name: "Proposer un lien" }),
    ).toBeNull();

    // When connectivity returns, only the outstanding private response is held.
    await act(() => onlineManager.setOnline(true));
    await waitFor(() => expect(readEligibility).toHaveBeenCalledTimes(1));
    expect(
      screen.getByRole("header", { name: "Informations" }),
    ).toBeOnTheScreen();
    await act(async () => privateRead.resolve());
    await waitFor(() => expect(client.isFetching()).toBe(0));

    // Then
    await waitFor(() =>
      expect(!!screen.queryByRole("button", { name: "Proposer un lien" })).toBe(
        canSubmit,
      ),
    );
    expect(!!screen.queryByRole("header", { name: "Lien de diffusion" })).toBe(
      canSubmit,
    );
    expect(
      screen.getByRole("header", { name: "Informations" }),
    ).toBeOnTheScreen();
  },
);

it("keeps match identities and independent missing sections without a zero score or guessed venue", async () => {
  // Given
  const user = userEvent.setup();
  await renderPage(<MatchScreen matchId={sportingId} />);
  expect(screen.getByRole("button", { name: "Retour" })).toBeOnTheScreen();
  expect(
    screen.getByRole("button", { name: "Signaler un problème" }),
  ).toBeOnTheScreen();

  // When
  await user.press(
    await screen.findByRole("link", {
      name: "Home - Score domicile : indisponible",
    }),
  );
  await user.press(screen.getByRole("link", { name: "Pool" }));

  // Then
  expect(mockPush).toHaveBeenCalledWith({
    pathname: "/teams/[teamId]",
    params: { teamId: sportingId },
  });
  expect(mockPush).toHaveBeenCalledWith({
    pathname: "/pools/[poolId]",
    params: { poolId: sportingId },
  });
  expect(screen.getByRole("link", { name: "Poule : Pool" })).toBeOnTheScreen();
  expect(screen.getByText("Heure à définir")).toBeOnTheScreen();
  expect(screen.getByText("À venir")).toBeOnTheScreen();
  expect(screen.getByLabelText("Lieu : -")).toBeOnTheScreen();
  expect(screen.getByLabelText("Arbitres : -")).toBeOnTheScreen();
  expect(screen.queryByText("0")).not.toBeOnTheScreen();
});

it("opens only effective safe contacts and labels the club municipality separately", async () => {
  // Given
  const website = "HTTP://Club.Example.Invalid/path?view=a%2Fb";
  club = {
    ...club,
    contacts: {
      phone: "+33 1 23 45 67 89",
      email: "club@example.invalid",
      website,
    },
    location: { latitude: 46.32, longitude: -0.46, label: "Niort" },
  };
  const open = jest.spyOn(Linking, "openURL").mockResolvedValue(undefined);
  const user = userEvent.setup();
  await renderPage(<ClubScreen clubId={sportingId} />);
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "À venir" });

  // When
  await user.press(
    await screen.findByRole("link", { name: "Téléphone : +33 1 23 45 67 89" }),
  );
  await user.press(
    screen.getByRole("link", { name: "E-mail du club : club@example.invalid" }),
  );
  await user.press(
    screen.getByRole("link", {
      name: `Site web : ${website}`,
    }),
  );

  await user.press(
    screen.getByRole("link", { name: "Ouvrir la commune sur la carte" }),
  );

  // Then
  expect(open.mock.calls.map(([url]) => url)).toEqual([
    "tel:+33123456789",
    "mailto:club%40example.invalid",
    website,
    expect.stringContaining(encodeURIComponent("46.32,-0.46")),
  ]);
  expect(
    screen.getByRole("header", { name: "Localisation" }),
  ).toBeOnTheScreen();
  expect(screen.getByText("Niort")).toBeOnTheScreen();
  expect(
    screen.getByLabelText("Localisation du club : Niort"),
  ).toBeOnTheScreen();
});

it.each(["provisional", "unconfirmed", "final"] as const)(
  "preserves the %s result, published zero and special notation independently of absent sets",
  async (state) => {
    // Given

    /** Provides this scenario’s controlled response without replacing the real query owners. */
    function scenarioResponse() {
      if (state === "final") {
        return "Terminé";
      }
      if (state === "provisional") {
        return "Score provisoire";
      }
      return "Résultat non confirmé";
    }

    match.match.result = {
      state,
      homeSets: 0,
      specialLabel: "Forfait extérieur",
      observedAt: "2026-10-24T14:00:00Z",
    };
    await renderPage(<MatchScreen matchId={sportingId} />);

    // When
    const score = await screen.findByLabelText("Score domicile : 0");

    // Then
    expect(score).toHaveTextContent("0");
    expect(
      screen.getByLabelText("Score extérieur : indisponible"),
    ).toHaveTextContent("-");
    expect(screen.getByText("Forfait extérieur")).toBeOnTheScreen();
    expect(screen.getByText(scenarioResponse())).toBeOnTheScreen();
    if (state !== "final") {
      expect(
        screen.getByText("Résultat définitif indisponible"),
      ).toBeOnTheScreen();
      expect(
        screen.queryByText(/ - Résultat définitif indisponible/),
      ).not.toBeOnTheScreen();
    }
    expect(screen.getByText("Détail des sets indisponible")).toBeOnTheScreen();
  },
);

it.each(["summary", "context"] as const)(
  "keeps the %s pool logo slot without a division or an invented media read",
  async (presentation) => {
    // Given: the accepted pool has no associated division.
    match.match.pool.classification = {};
    match.match.pool.pool.name =
      "Championnat interdépartemental de la Vallée et des Montagnes \u00B7 Poule A \u00B7 Phase initiale";

    // When
    await renderPage(
      <MatchSummary match={match.match} presentation={presentation} />,
    );

    // Then: real identities remain readable without a fabricated division or logo request.
    expect(
      screen.getByRole("image", {
        name: `Logo absent : ${match.match.pool.pool.name}`,
      }),
    ).toBeOnTheScreen();
    expect(
      screen.getByRole("header", { name: match.match.pool.pool.name }),
    ).toBeOnTheScreen();
    expect(screen.getByText(match.match.home.name)).toBeOnTheScreen();
    expect(screen.getByText(match.match.away.name)).toBeOnTheScreen();
    expect(
      mockFetch.mock.calls.some(([url]) =>
        new URL(url).pathname.endsWith("/logo"),
      ),
    ).toBe(false);
  },
);

it("keeps the full Match summary readable when its competition badge fails to decode", async () => {
  // Given
  const divisionId = "00000000-0000-4000-8000-000000000013";
  const division = {
    id: divisionId,
    name: "Prénationale",
    color: "#C74750",
    gradient: null,
    logoUrl: `/divisions/${divisionId}/logo`,
  };
  match.match.pool.classification = { division };
  match.match.category = "completed";
  match.match.result = {
    state: "final",
    homeSets: 3,
    awaySets: 1,
    observedAt: "2026-10-25T20:00:00Z",
  };
  await renderPage(<MatchSummary match={match.match} />);
  const badgeSlot = screen.getByRole("image", { name: "Logo : Prénationale" });
  expect(screen.getByTestId("sporting-logo-atmosphere")).toBeOnTheScreen();

  // When
  await fireEvent(
    within(badgeSlot).getByTestId("sporting-logo-image"),
    "error",
    {
      nativeEvent: { error: "Competition badge decoding failed" },
    },
  );

  // Then
  expect(
    screen.getByRole("image", { name: "Logo indisponible : Prénationale" }),
  ).toBeOnTheScreen();
  expect(
    screen.queryByTestId("sporting-logo-atmosphere"),
  ).not.toBeOnTheScreen();
  expect(
    screen.getByRole("header", { name: match.match.pool.pool.name }),
  ).toBeOnTheScreen();
  expect(screen.getByLabelText("Score domicile : 3")).toHaveTextContent("3");
  expect(screen.getByLabelText("Score extérieur : 1")).toHaveTextContent("1");
});

it.each(["provisional", "unconfirmed"] as const)(
  "retains the full %s uncertainty when the contribution context has no status band",
  async (state) => {
    // Given
    match.match.result = {
      state,
      homeSets: 2,
      awaySets: 1,
      observedAt: "2026-10-24T14:00:00Z",
    };

    // When
    await renderPage(
      <MatchSummary match={match.match} presentation="context" />,
    );

    // Then
    expect(
      screen.getByText(
        state === "provisional"
          ? "Résultat provisoire - Résultat définitif indisponible"
          : "Résultat non confirmé - Résultat définitif indisponible",
      ),
    ).toBeOnTheScreen();
    expect(screen.getByLabelText("Score domicile : 2")).toHaveTextContent("2");
    expect(screen.getByLabelText("Score extérieur : 1")).toHaveTextContent("1");
    expect(screen.queryByRole("link")).not.toBeOnTheScreen();
  },
);

it("keeps a sharp Score crest when its same-source decorative light fails", async () => {
  // Given: each score identity supplies its own current admitted logo.
  match.match.home.logoUrl = `/teams/${match.match.home.id}/logo`;
  match.match.away.logoUrl = `/teams/${match.match.away.id}/logo`;
  await renderPage(
    <MatchSetScores
      match={match.match}
      sets={{
        observedAt: "2026-10-24T14:00:00Z",
        items: [{ home: 25, away: 0 }],
      }}
    />,
  );
  const foregroundSlot = screen.getByRole("image", {
    name: `Logo : ${match.match.home.name}`,
  });
  const foreground = within(foregroundSlot).getByTestId("sporting-logo-image");
  const atmosphere = screen.getByTestId(
    `match-score-atmosphere-${match.match.home.id}`,
  );
  const uri = `https://api.example.invalid${match.match.home.logoUrl}`;
  expect(foreground).toHaveProp("source", expect.arrayContaining([{ uri }]));
  expect(atmosphere).toHaveProp("source", { uri, cache: "reload" });
  await fireEvent(foreground, "display");

  // When
  await fireEvent(atmosphere, "error", {
    nativeEvent: { error: "Decorative image decoding failed" },
  });
  await userEvent.press(
    screen.getByRole("link", {
      name: `Ouvrir l’équipe ${match.match.home.name} - Domicile`,
    }),
  );

  // Then
  expect(
    screen.queryByTestId(`match-score-atmosphere-${match.match.home.id}`),
  ).not.toBeOnTheScreen();
  expect(mockPush).toHaveBeenCalledWith({
    pathname: "/teams/[teamId]",
    params: { teamId: match.match.home.id },
  });
  expect(
    screen.getByRole("link", {
      name: `Ouvrir l’équipe ${match.match.away.name} - Extérieur`,
    }),
  ).toBeOnTheScreen();
  expect(
    screen.getByRole("image", {
      name: `Logo : ${match.match.home.name}`,
      busy: false,
    }),
  ).toBeOnTheScreen();
  expect(
    screen.getByTestId(`match-score-atmosphere-${match.match.away.id}`),
  ).toBeOnTheScreen();
  expect(screen.getByLabelText("Set 1 : 25 à 0")).toBeOnTheScreen();
});

it("withdraws only the failed Score crest and its associated halo", async () => {
  // Given
  match.match.home.logoUrl = `/teams/${match.match.home.id}/logo`;
  match.match.away.logoUrl = `/teams/${match.match.away.id}/logo`;
  await renderPage(
    <MatchSetScores
      match={match.match}
      sets={{
        observedAt: "2026-10-24T14:00:00Z",
        items: [{ home: 25, away: 0 }],
      }}
    />,
  );
  const haloId = `match-score-atmosphere-${match.match.home.id}`;
  expect(screen.getByTestId(haloId)).toBeOnTheScreen();

  // When
  const crestSlot = screen.getByRole("image", {
    name: `Logo : ${match.match.home.name}`,
  });
  await fireEvent(
    within(crestSlot).getByTestId("sporting-logo-image"),
    "error",
    {
      nativeEvent: { error: "Score crest decoding failed" },
    },
  );

  // Then
  expect(screen.queryByTestId(haloId)).not.toBeOnTheScreen();
  expect(
    screen.getByRole("image", {
      name: `Logo indisponible : ${match.match.home.name}`,
    }),
  ).toBeOnTheScreen();
  expect(
    screen.getByRole("image", { name: `Logo : ${match.match.away.name}` }),
  ).toBeOnTheScreen();
  expect(
    screen.getByTestId(`match-score-atmosphere-${match.match.away.id}`),
  ).toBeOnTheScreen();
  expect(screen.getByLabelText("Set 1 : 25 à 0")).toBeOnTheScreen();
});

it("retains exact published set points and separates the match venue from a club municipality", async () => {
  // Given
  match.sets = {
    observedAt: "2026-10-24T14:00:00Z",
    items: [
      { home: 25, away: 0 },
      { home: 23, away: 25 },
    ],
  };
  match.venueName = "Gymnase des Rives";
  match.venueAddress = "12 rue des Sports, Niort";
  match.referees = ["Arbitre de démonstration"];
  const open = jest.spyOn(Linking, "openURL").mockResolvedValue(undefined);
  const user = userEvent.setup();
  await renderPage(<MatchScreen matchId={sportingId} />);

  // When
  await user.press(
    await screen.findByRole("link", {
      name: "Lieu : Gymnase des Rives - 12 rue des Sports, Niort",
    }),
  );

  // Then
  expect(screen.getByLabelText("Set 1 : 25 à 0")).toBeOnTheScreen();
  expect(screen.getByLabelText("Set 2 : 23 à 25")).toBeOnTheScreen();
  expect(
    screen.getByLabelText("Arbitres : Arbitre de démonstration"),
  ).toBeOnTheScreen();
  expect(open).toHaveBeenCalledWith(
    expect.stringContaining(encodeURIComponent(match.venueAddress)),
  );
  expect(screen.queryByText("Commune du club")).not.toBeOnTheScreen();
});

it("keeps missing or unusable contacts inert", async () => {
  // Given
  club.contacts = {
    phone: "*123#",
    website: "https://private:password@example.invalid",
  };
  await renderPage(<ClubScreen clubId={sportingId} />);
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "À venir" });
  await screen.findByText(club.club.name);

  // When
  const links = screen.queryAllByRole("link");

  // Then
  expect(links).toHaveLength(0);
  expect(
    screen.queryByRole("link", { name: "Ouvrir la commune sur la carte" }),
  ).not.toBeOnTheScreen();
  expect(
    screen.queryByLabelText(/^Localisation du club :/),
  ).not.toBeOnTheScreen();
  expect(screen.getByText("Commune non renseignée")).toBeOnTheScreen();
  expect(screen.getByText("Non renseigné")).toBeOnTheScreen();
});

it("reports a refused external opening while keeping club information usable", async () => {
  // Given
  club.contacts = { website: "https://club.example.invalid" };
  jest.spyOn(Linking, "openURL").mockRejectedValue(new Error("No handler"));
  const user = userEvent.setup();
  await renderPage(<ClubScreen clubId={sportingId} />);
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "À venir" });

  // When
  await user.press(
    await screen.findByRole("link", {
      name: "Site web : https://club.example.invalid",
    }),
  );

  // Then
  expect(await screen.findByRole("alert")).toHaveTextContent(
    "Une erreur est survenue. Veuillez réessayer plus tard.",
  );
  expect(screen.getByText(club.club.name)).toBeOnTheScreen();
});

it("hides retained club teams when their parent becomes unavailable", async () => {
  // Given
  const user = userEvent.setup();
  await renderPage(<ClubScreen clubId={sportingId} />);
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "À venir" });
  await user.press(await screen.findByRole("tab", { name: "Équipes" }));
  await screen.findByRole("link", { name: team.team.team.name });
  mockFetch.mockImplementation((url: string) =>
    url.endsWith(`/clubs/${sportingId}`)
      ? Promise.resolve(Response.json({ status: 404 }, { status: 404 }))
      : reads(url),
  );

  // When
  await act(async () => {
    await client.refetchQueries({
      predicate: (query) => query.queryKey.includes(`/clubs/${sportingId}`),
    });
  });

  // Then
  expect(await screen.findByRole("alert")).toHaveTextContent(
    "Oups, une erreur est survenue",
  );
  expect(screen.queryByText(team.team.team.name)).not.toBeOnTheScreen();
});

it("distinguishes an empty club season from a failed team read", async () => {
  // Given
  let failed = true;
  mockFetch.mockImplementation((url: string) => {
    if (url.includes("/teams?")) {
      if (failed) {
        return Promise.reject(new TypeError("offline"));
      }
      return Promise.resolve(Response.json({ seasonId: season.id, items: [] }));
    }
    return reads(url);
  });
  const user = userEvent.setup();
  await renderPage(<ClubScreen clubId={sportingId} />);
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "À venir" });
  await user.press(await screen.findByRole("tab", { name: "Équipes" }));

  // When
  await screen.findByRole("alert");

  // Then
  expect(
    screen.queryByText("Pas d’équipe à afficher cette saison"),
  ).not.toBeOnTheScreen();
  expect(screen.queryByLabelText("Actualiser les données")).toBeNull();
  // When: a failed initial catalogue is revisited, only its explicit card action may retry.
  await user.press(screen.getByRole("tab", { name: "Infos" }));
  await user.press(screen.getByRole("tab", { name: "Équipes" }));
  await screen.findByRole("alert");

  // Then
  expect(
    mockFetch.mock.calls.filter(([url]) => String(url).includes("/teams?")),
  ).toHaveLength(1);
  failed = false;
  // When
  await user.press(screen.getByRole("button", { name: "Réessayer" }));
  // Then
  expect(
    await screen.findByText("Pas d’équipe à afficher cette saison"),
  ).toBeOnTheScreen();
  expect(screen.getByLabelText("Actualiser les données")).toBeDisabled();
  await user.press(screen.getByRole("button", { name: "Actualiser" }));
  expect(
    mockFetch.mock.calls.filter(([url]) => String(url).includes("/teams?")),
  ).toHaveLength(3);
});

it("masks a failed club-team catalogue and retries only that season while sibling tabs stay usable", async () => {
  // Given: the club header, selection and accepted team catalogue have their real Query owners.
  const user = userEvent.setup();
  await renderPage(<ClubScreen clubId={sportingId} />);
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "À venir" });
  await user.press(screen.getByRole("tab", { name: "Équipes" }));
  await screen.findByRole("link", { name: team.team.team.name });
  mockFetch
    .mockClear()
    .mockImplementation((url: string) =>
      url.includes("/teams?")
        ? Promise.reject(new TypeError("offline"))
        : reads(url),
    );

  // When
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");
  await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });

  // Then: Query retains the catalogue while its card replaces the failed tab content.
  expect(
    screen.queryByRole("link", { name: team.team.team.name }),
  ).not.toBeOnTheScreen();
  expect(screen.getByRole("button", { name: "Réessayer" })).toBeOnTheScreen();
  expect(screen.getAllByRole("alert")).toHaveLength(1);
  expect(screen.getByText(club.club.name)).toBeOnTheScreen();
  expect(
    screen.getByRole("tab", { name: "Équipes", selected: true }),
  ).toBeOnTheScreen();

  // When
  mockFetch.mockImplementation(reads);
  await user.press(screen.getByRole("button", { name: "Réessayer" }));

  // Then
  expect(
    await screen.findByRole("link", { name: team.team.team.name }),
  ).toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.map(([url]) => {
      const target = new URL(url);
      return [target.pathname, target.searchParams.get("seasonId")];
    }),
  ).toEqual([
    [`/clubs/${sportingId}/teams`, season.id],
    [`/clubs/${sportingId}/teams`, season.id],
  ]);
});

it("suppresses a retained team after a current visibility refusal", async () => {
  // Given
  const user = userEvent.setup();
  await renderPage(<TeamScreen teamId={sportingId} />);
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "À venir" });
  await screen.findByText(team.team.team.name);
  mockFetch.mockImplementation((url: string) =>
    url.endsWith(`/teams/${sportingId}`)
      ? Promise.resolve(
          Response.json({ title: "Unavailable", status: 404 }, { status: 404 }),
        )
      : reads(url),
  );

  // When
  await act(async () => {
    await client.refetchQueries({
      predicate: (q) => q.queryKey.includes(`/teams/${sportingId}`),
    });
  });

  // Then
  expect(await screen.findByRole("alert")).toHaveTextContent(
    "Oups, une erreur est survenue",
  );
  await waitFor(() =>
    expect(screen.queryByText(team.team.team.name)).not.toBeOnTheScreen(),
  );
  // When
  await user.press(screen.getByRole("button", { name: "Retour" }));
  // Then
  expect(mockBack).toHaveBeenCalledTimes(1);
});

const teamDivisionId = "00000000-0000-4000-8000-000000000013";
const teamDivision = {
  id: teamDivisionId,
  name: "Division des Deux Rives",
  color: "#168C8C",
  gradient: null,
  logoUrl: `/divisions/${teamDivisionId}/logo`,
};

it("keeps the team's own division artwork when its foreground team logo fails", async () => {
  // Given: the team and its pool belong to the same division, with separate crest and division images.
  team.team.team.logoUrl = `/teams/${sportingId}/logo`;
  team.team.classification.division = teamDivision;
  team.participations[0].classification.division = teamDivision;
  await renderPage(<TeamScreen teamId={sportingId} />);
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "À venir" });
  const slot = await screen.findByRole("image", {
    name: `Logo : ${team.team.team.name}`,
  });

  // When
  await fireEvent(within(slot).getByTestId("sporting-logo-image"), "error", {
    nativeEvent: { error: "Native decode failed" },
  });

  // Then
  await screen.findByRole("image", {
    name: `Logo indisponible : ${team.team.team.name}`,
  });
  expect(screen.getByTestId("sporting-logo-atmosphere")).toHaveProp("source", {
    uri: `https://api.example.invalid${teamDivision.logoUrl}`,
    cache: "reload",
  });
  expect(screen.getByText(team.team.team.name)).toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.filter(([url]) => String(url).includes("/logo")),
  ).toHaveLength(0);
});
it("keeps sharp artwork, classification and the follow action usable when the decorative image fails", async () => {
  // Given: only HTTP and native image events are controlled; the page keeps its actual read owners.
  const user = userEvent.setup();
  const follow = jest.fn();
  team.team.team.logoUrl = `/teams/${sportingId}/logo`;
  team.team.classification = {
    division: teamDivision,
    format: "6x6",
    gender: "female",
  };
  await renderPage(
    <TeamScreen
      teamId={sportingId}
      renderFollow={() => (
        <Button label="Suivre cette équipe" onPress={follow} />
      )}
    />,
  );
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "À venir" });
  const slot = await screen.findByRole("image", {
    name: `Logo : ${team.team.team.name}`,
  });
  await fireEvent(within(slot).getByTestId("sporting-logo-image"), "display");

  // When
  await fireEvent(screen.getByTestId("sporting-logo-atmosphere"), "error", {
    nativeEvent: { error: "Decorative image decoding failed" },
  });

  // Then
  expect(
    screen.queryByTestId("sporting-logo-atmosphere"),
  ).not.toBeOnTheScreen();
  expect(
    screen.getByRole("image", {
      name: `Logo : ${team.team.team.name}`,
      busy: false,
    }),
  ).toBeOnTheScreen();
  expect(screen.getByText(team.team.team.name)).toBeOnTheScreen();
  expect(screen.getByText("Division des Deux Rives")).toBeOnTheScreen();
  expect(screen.getByText(season.label)).toBeOnTheScreen();
  const action = screen.getByRole("button", { name: "Suivre cette équipe" });
  expect(action).toBeEnabled();

  // When
  await user.press(action);

  // Then: the entity owner still receives the ordinary action, without any extra logo read.
  expect(follow).toHaveBeenCalledTimes(1);
  expect(
    mockFetch.mock.calls.filter(([url]) => String(url).includes("/logo")),
  ).toHaveLength(0);
});
it("keeps versioned public artwork in native memory and withdraws both layers after refusal", async () => {
  // Given
  const logoUrl = `/teams/${sportingId}/logo?v=${"a".repeat(64)}`;
  team.team.team.logoUrl = logoUrl;
  team.team.classification.division = teamDivision;
  await renderPage(<TeamScreen teamId={sportingId} />);
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "À venir" });
  const slot = await screen.findByRole("image", {
    name: `Logo : ${team.team.team.name}`,
  });
  const image = within(slot).getByTestId("sporting-logo-image");
  expect(image).toHaveProp(
    "source",
    expect.arrayContaining([{ uri: `https://api.example.invalid${logoUrl}` }]),
  );
  expect(image).toHaveProp("cachePolicy", "memory");
  expect(screen.getByTestId("sporting-logo-atmosphere")).toBeOnTheScreen();
  mockFetch.mockImplementation((url: string) =>
    new URL(url).pathname.endsWith(`/teams/${sportingId}`)
      ? Promise.resolve(Response.json({}, { status: 403 }))
      : reads(url),
  );

  // When
  await act(async () =>
    client.refetchQueries({ queryKey: [`/teams/${sportingId}`], exact: true }),
  );

  // Then
  await waitFor(() =>
    expect(
      screen.queryByRole("image", { name: `Logo : ${team.team.team.name}` }),
    ).not.toBeOnTheScreen(),
  );
  expect(
    screen.queryByTestId("sporting-logo-atmosphere"),
  ).not.toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.filter(([url]) => String(url).includes("/logo")),
  ).toHaveLength(0);
});
it("shows a versioned replacement after an uncached legacy logo fails", async () => {
  // Given
  team.team.team.logoUrl = `/teams/${sportingId}/logo`;
  const replacementUrl = `/teams/${sportingId}/logo?v=${"b".repeat(64)}`;
  await renderPage(<TeamScreen teamId={sportingId} />);
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "À venir" });
  const originalSlot = await screen.findByRole("image", {
    name: `Logo : ${team.team.team.name}`,
  });
  const originalImage = within(originalSlot).getByTestId("sporting-logo-image");
  expect(originalImage).toHaveProp("cachePolicy", "none");
  await fireEvent(originalImage, "error", {
    nativeEvent: { error: "Native decode failed" },
  });
  await screen.findByRole("image", {
    name: `Logo indisponible : ${team.team.team.name}`,
  });

  // When
  team = {
    ...team,
    team: {
      ...team.team,
      team: {
        ...team.team.team,
        logoUrl: replacementUrl,
      },
    },
  };
  await act(async () =>
    client.refetchQueries({ queryKey: [`/teams/${sportingId}`], exact: true }),
  );

  // Then
  const replacementSlot = await screen.findByRole("image", {
    name: `Logo : ${team.team.team.name}`,
  });
  expect(within(replacementSlot).getByTestId("sporting-logo-image")).toHaveProp(
    "source",
    expect.arrayContaining([
      {
        uri: `https://api.example.invalid${replacementUrl}`,
      },
    ]),
  );
  expect(
    screen.queryByRole("image", {
      name: `Logo indisponible : ${team.team.team.name}`,
    }),
  ).not.toBeOnTheScreen();
});

it("reuses one versioned download for a crest and its halo when reopening a card", async () => {
  // Given
  const firstUrl = `/clubs/${sportingId}/logo?v=${"a".repeat(64)}`;
  const replacementUrl = `/clubs/${sportingId}/logo?v=${"b".repeat(64)}`;
  const firstImage = "data:image/png;base64,Zmlyc3Q=";
  const replacementImage = "data:image/png;base64,c2Vjb25k";
  jest
    .spyOn(nativePreview, "binaryImagePreview")
    .mockResolvedValueOnce(firstImage)
    .mockResolvedValueOnce(replacementImage);
  mockFetch.mockImplementation((url: string, request?: RequestInit) =>
    new URL(url).pathname === `/clubs/${sportingId}/logo`
      ? Promise.resolve(
          new Response("synthetic image", {
            headers: { "Content-Type": "image/png" },
          }),
        )
      : reads(url, request),
  );
  const card = (logoUrl: string) => (
    <MatchLogo
      kind="club"
      identity={{ id: sportingId, name: "Volley", logoUrl }}
    />
  );
  const opened = await renderPage(card(firstUrl));
  expect(await screen.findByTestId("sporting-logo-atmosphere")).toHaveProp(
    "source",
    expect.objectContaining({ uri: firstImage }),
  );
  expect(screen.getByTestId("sporting-logo-image")).toHaveProp(
    "source",
    expect.arrayContaining([{ uri: firstImage }]),
  );

  // When
  await opened.rerender(<Text>Closed resource</Text>);
  await opened.rerender(card(firstUrl));
  expect(await screen.findByTestId("sporting-logo-atmosphere")).toHaveProp(
    "source",
    expect.objectContaining({ uri: firstImage }),
  );
  await opened.rerender(card(replacementUrl));

  // Then
  await waitFor(() =>
    expect(screen.getByTestId("sporting-logo-atmosphere")).toHaveProp(
      "source",
      expect.objectContaining({ uri: replacementImage }),
    ),
  );
  expect(
    mockFetch.mock.calls
      .map(([url]) => String(url))
      .filter((url) => new URL(url).pathname === `/clubs/${sportingId}/logo`),
  ).toEqual([
    `https://api.example.invalid${firstUrl}`,
    `https://api.example.invalid${replacementUrl}`,
  ]);
});
it.each([
  { kind: "team", resource: "teams", background: teamDivision.logoUrl },
  { kind: "pool", resource: "pools", background: teamDivision.logoUrl },
  { kind: "club", resource: "clubs", background: `/clubs/${sportingId}/logo` },
] as const)(
  "draws the admitted background behind a $kind result",
  async ({ kind, resource, background }) => {
    // Given: the foreground entity and its division have distinguishable sources.
    const identity = {
      id: sportingId,
      name: "Volley des Rives",
      logoUrl: `/${resource}/${sportingId}/logo`,
    };

    // When
    await renderPage(
      <SportingEntityCard
        identity={identity}
        kind={kind}
        classification={
          kind === "club" ? undefined : { division: teamDivision }
        }
        onOpen={jest.fn()}
      />,
    );

    // Then
    const link = screen.getByRole("link", { name: /Volley des Rives/ });
    const card = within(link);
    const halo = card.getByTestId("sporting-logo-atmosphere");
    expect(halo).toHaveProp("source", {
      uri: `https://api.example.invalid${background}`,
      cache: "reload",
    });
    expect(card.getByTestId("sporting-logo-fallback")).toBeVisible();
    expect(halo).not.toBeVisible();
    await fireEvent(halo, "load");
    if (kind === "team") {
      await waitFor(() => expect(halo).toBeVisible());
    } else {
      expect(halo).not.toBeVisible();
    }

    // When the foreground reaches the native surface, same-source halos may appear.
    await fireEvent(card.getByTestId("sporting-logo-image"), "display");

    // Then
    expect(card.queryByTestId("sporting-logo-fallback")).not.toBeOnTheScreen();
    await waitFor(() => expect(halo).toBeVisible());
  },
);

it("retains the club teams when returning to a visited tab without an implicit reread", async () => {
  // Given
  const user = userEvent.setup();
  await renderPage(<ClubScreen clubId={sportingId} />);
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "À venir" });
  await user.press(await screen.findByRole("tab", { name: "Équipes" }));
  await screen.findByRole("link", { name: team.team.team.name });
  mockFetch.mockClear();

  // When
  await user.press(screen.getByRole("tab", { name: "Infos" }));
  await user.press(screen.getByRole("tab", { name: "Équipes" }));

  // Then
  expect(
    screen.getByRole("link", { name: team.team.team.name }),
  ).toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.filter(([url]) => String(url).includes("/teams?")),
  ).toHaveLength(0);
});

it("shows the known match competition independently of a generic pool name", async () => {
  // Given
  match.match.pool.competitionName = "Championnat de démonstration";
  match.match.pool.phaseName = "Phase 2";
  await renderPage(<MatchScreen matchId={sportingId} />);

  // When
  await screen.findByRole("link", {
    name: "Poule : Pool - Championnat de démonstration - Phase 2",
  });

  // Then
  expect(
    screen.getByText("Championnat de démonstration - Phase 2"),
  ).toBeOnTheScreen();
});

it("rereads common club information on a fresh opening while retaining the same QueryClient", async () => {
  // Given
  const opened = await renderPage(<ClubScreen clubId={sportingId} />);
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "À venir" });
  await screen.findByText(club.club.name);
  await opened.rerender(<Text>Closed resource</Text>);
  club = {
    ...club,
    club: { ...club.club, name: "Corrected public club" },
    seasons: [olderSeason],
  };
  mockFetch.mockClear();

  // When
  await opened.rerender(<ClubScreen clubId={sportingId} />);

  // Then
  expect(await screen.findByText("Corrected public club")).toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.filter(([url]) =>
      String(url).endsWith(`/clubs/${sportingId}`),
    ),
  ).toHaveLength(1);
});

it("retries a previous common read failure on a fresh resource opening", async () => {
  // Given
  mockFetch.mockImplementation((url: string) =>
    url.endsWith(`/teams/${sportingId}`)
      ? Promise.reject(new TypeError("offline"))
      : reads(url),
  );
  const opened = await renderPage(<TeamScreen teamId={sportingId} />);
  await screen.findByRole("alert");
  await opened.rerender(<Text>Closed resource</Text>);
  mockFetch.mockImplementation(reads);

  // When
  await opened.rerender(<TeamScreen teamId={sportingId} />);
  await layoutSportingPage();

  // Then
  expect(await screen.findByText(team.team.team.name)).toBeOnTheScreen();
});

it("refreshes the active club team tab only and preserves the selected season", async () => {
  // Given
  const user = userEvent.setup();
  await renderPage(<ClubScreen clubId={sportingId} />, "club-season");
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "À venir" });
  await screen.findByText(club.club.name);
  await user.press(screen.getByRole("tab", { name: "Équipes" }));
  await screen.findByRole("link", { name: team.team.team.name });
  await user.press(screen.getByRole("button", { name: "Saison du club" }));
  await user.press(screen.getByRole("radio", { name: olderSeason.label }));
  await layoutNativeTabs();
  await waitFor(() =>
    expect(screen.getByLabelText("Actualiser les données")).not.toBeBusy(),
  );
  mockFetch.mockClear();

  // When
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

  // Then
  await waitFor(() => expect(mockFetch).toHaveBeenCalledTimes(1));
  const request = new URL(String(mockFetch.mock.calls[0][0]));
  expect(request.pathname).toBe(`/clubs/${sportingId}/teams`);
  expect(request.searchParams.get("seasonId")).toBe(olderSeason.id);
  expect(
    screen.getByRole("button", { name: "Saison du club" }),
  ).toHaveAccessibilityValue({ text: olderSeason.label });
  expect(
    screen.getByRole("tab", { name: "Équipes", selected: true }),
  ).toBeOnTheScreen();
});

it("opens the generated club-season calendar with its own explicit refresh", async () => {
  // Given
  const user = userEvent.setup();
  await renderPage(<ClubScreen clubId={sportingId} />);
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "À venir" });
  await screen.findByText(club.club.name);

  // When
  await user.press(screen.getByRole("tab", { name: "À venir" }));

  // Then
  await screen.findByText("Pas de match pour cette sélection");
  expect(screen.getByLabelText("Actualiser les données")).toBeDisabled();
  expect(screen.getByRole("button", { name: "Actualiser" })).toBeOnTheScreen();
  const request = mockFetch.mock.calls
    .map(([url]) => new URL(url))
    .find((url) => url.pathname === "/matches");
  expect(request?.searchParams.get("clubId")).toBe(sportingId);
  expect(request?.searchParams.get("seasonId")).toBe(season.id);
  expect(request?.searchParams.get("category")).toBe("upcoming");
});

it.each([
  "https://foreign.example.invalid/logo.png",
  "https://reader:secret@api.example.invalid/logo.png",
  "javascript:alert(1)",
])("keeps an unsafe public logo reference inert: %s", async (logoUrl) => {
  // Given
  team.team.team.logoUrl = logoUrl;

  // When
  await renderPage(<TeamScreen teamId={sportingId} />);
  await layoutSportingPage();
  await screen.findByRole("tab", { name: "À venir" });

  // Then
  expect(
    await screen.findByRole("image", {
      name: `Logo indisponible : ${team.team.team.name}`,
    }),
  ).toBeOnTheScreen();
  expect(screen.getByText(team.team.team.name)).toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.some(([url]) => String(url).includes("/logo")),
  ).toBe(false);
});
