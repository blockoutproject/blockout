import {
  useLayoutEffect,
  useState as useQueryFixtureState,
  type PropsWithChildren as QueryFixtureProps,
} from "react";
import {
  useQueryClient,
  type QueryClient,
  QueryClientProvider,
  type InfiniteData,
} from "@tanstack/react-query";
import { layoutNativeTabs } from "@/shared/native/test-support/tab-view-native";
import { Keyboard } from "react-native";
import { GestureHandlerRootView } from "react-native-gesture-handler";
import { SafeAreaProvider } from "react-native-safe-area-context";
import { router } from "expo-router";
import { renderRouter } from "expo-router/testing-library";
import type { DiscoveryPage } from "../api/discovery-queries";
import { createDiscoveryContext } from "../api/discovery-context";
import {
  act,
  cleanup,
  fireEvent,
  screen,
  userEvent,
  waitFor,
  within,
} from "@testing-library/react-native";
import { SearchJourneyLayout } from "../test-support/search-journey-layout";
import { SearchScreen } from "../screens/search-screen";
import ClubRoute from "@/app/(ordinary)/(tabs)/(discovery,home,notifications,profile)/clubs/[clubId]";
import { SearchFilters } from "../components/search-filters";
import { SearchFilterChoice } from "../components/search-filter-choice";
import { AccountFeedbackProvider } from "@/features/accounts/test-support/account-feedback-provider";
import { AccountSessionProvider } from "@/features/accounts/session/account-session-provider";
import {
  mockAuth0,
  credentialsFor,
} from "@/features/accounts/test-support/native-auth0";
import { initializeV2Installation } from "@/features/onboarding/initialize-v2-installation";
import { ApplicationAccessProvider } from "@/features/access/queries/use-application-access";
import { applicationAccessResponse } from "@/shared/api/test-support/application-access";
import { createQueryClient } from "@/shared/query/query-client";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { AdEventType } from "react-native-google-mobile-ads";
import { createInstallationAdvertisingPrivacy } from "@/features/advertising/advertising-privacy";
import { AdvertisingProvider } from "@/features/advertising/advertising-provider";
import { controlledInterstitial } from "@/features/advertising/test-support/interstitial";
import {
  AccessAdmissionProvider,
  useAccessAdmission,
} from "@/features/access/queries/use-access-admission";
import { ProProvider, usePro } from "@/features/pro";
import type { ProContext } from "@/features/pro/pro-provider";
import { mockPurchases } from "@/features/pro/test-support/native-purchases";
import {
  customerInfo,
  entitlement,
} from "@/features/pro/test-support/customer-info";
import { accountResponse } from "@/features/accounts/test-support/account-response";
import * as proSessionModule from "@/features/pro/pro-session";
import { prepareProNativeIO } from "@/features/pro/test-support/pro-harness";
import {
  useAccountSession,
  type AccountSession,
} from "@/features/accounts/session/account-session-provider";
import TeamRoute from "@/app/(ordinary)/(tabs)/(discovery,home,notifications,profile)/teams/[teamId]";
import PoolRoute from "@/app/(ordinary)/(tabs)/(discovery,home,notifications,profile)/pools/[poolId]";

jest.mock("react-native-google-mobile-ads", () => ({
  ...jest.requireActual("@/features/advertising/test-support/native-privacy")
    .nativeAdvertising,
  AdEventType: {
    LOADED: "loaded",
    OPENED: "opened",
    CLOSED: "closed",
    ERROR: "error",
  },
  InterstitialAd: { createForAdRequest: jest.fn(() => mockCreateAd()) },
}));
jest.mock("expo-constants", () => ({
  __esModule: true,
  default: {
    expoConfig: {
      extra: {
        advertising: {
          ios: { adUnitId: "synthetic-unit" },
          android: { adUnitId: "synthetic-unit" },
        },
        revenueCat: { iosApiKey: "test_public", androidApiKey: "test_public" },
      },
    },
  },
}));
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
jest.mock("expo/fetch", () => ({
  fetch: (...args: unknown[]) => mockFetch(...args),
}));

const mockFetch = jest.fn();
const mockCreateAd = jest.fn(controlledInterstitial);
let ad = controlledInterstitial();
let privacy: ReturnType<typeof createInstallationAdvertisingPrivacy>;
let session: AccountSession;
let pro: ProContext;
let admitted: boolean;
const environment = { ...process.env };
const firstId = "aaaaaaaa-0000-4000-8000-000000000001";
let accountProfile = accountResponse({ accountId: firstId });
const secondId = "bbbbbbbb-0000-4000-8000-000000000002";
const season = { id: firstId, label: "2026/2027", startYear: 2026 };
let client: QueryClient;
let publicClient = createQueryClient();

/** Only HTTP is controlled: generated transport, Query, admission, session, shared paging and Router stay real. */
function publicReads(url: string): Promise<Response> {
  const parsed = new URL(url);
  if (parsed.pathname.endsWith("/application-access")) {
    return Promise.resolve(Response.json(applicationAccessResponse()));
  }
  if (parsed.pathname.endsWith("/accounts/me")) {
    return Promise.resolve(Response.json(accountProfile));
  }
  if (parsed.pathname.endsWith("/sporting-search-options")) {
    return Promise.resolve(
      Response.json({
        resourceType: parsed.searchParams.get("resourceType"),
        seasons: [season],
        divisions: [
          { id: secondId, name: "Nationale", color: "#112233", gradient: null },
        ],
        formats: ["6x6"],
        genders: ["female"],
      }),
    );
  }
  if (parsed.pathname.endsWith("/clubs")) {
    return Promise.resolve(
      Response.json({
        clubs: [
          { club: { id: firstId, name: "Volley" }, city: "Lyon" },
          { club: { id: secondId, name: "Volley" }, city: "Niort" },
        ],
        nextCursor: "next",
      }),
    );
  }
  if (parsed.pathname.endsWith(`/clubs/${secondId}`)) {
    return Promise.resolve(
      Response.json({
        club: { id: secondId, name: "Volley Niort" },
        contacts: {},
        seasons: [],
      }),
    );
  }
  if (parsed.pathname.endsWith(`/teams/${firstId}`)) {
    return Promise.resolve(
      Response.json({
        team: {
          team: { id: firstId, name: "Selected team" },
          season,
          classification: {},
          professional: false,
        },
        participations: [],
      }),
    );
  }
  if (parsed.pathname.endsWith(`/pools/${firstId}`)) {
    return Promise.resolve(
      Response.json({
        pool: {
          pool: { id: firstId, name: "Selected pool" },
          season,
          classification: {},
        },
      }),
    );
  }
  if (parsed.pathname.endsWith("/standings")) {
    return Promise.resolve(
      Response.json({
        poolId: firstId,
        availability: "not-published",
        columns: [],
        rows: [],
      }),
    );
  }
  if (parsed.pathname.endsWith("/participants")) {
    return Promise.resolve(Response.json({ poolId: firstId, items: [] }));
  }
  if (parsed.pathname.endsWith("/matches")) {
    return Promise.resolve(
      Response.json({
        category: parsed.searchParams.get("category"),
        timeZone: parsed.searchParams.get("timeZone"),
        evaluatedAt: new Date().toISOString(),
        days: [],
      }),
    );
  }
  if (parsed.pathname.endsWith("/teams")) {
    return Promise.resolve(
      Response.json({
        teams: [
          {
            team: { id: firstId, name: "Volley" },
            club: { id: secondId, name: "Club public" },
            season,
            classification: { format: "6x6", gender: "female" },
            professional: false,
          },
        ],
      }),
    );
  }
  if (parsed.pathname.endsWith("/pools")) {
    return Promise.resolve(
      Response.json({
        pools: [
          {
            pool: { id: firstId, name: "Poule A" },
            season,
            classification: {},
            competitionName: "Ligue publique",
            phaseName: "Finale",
          },
        ],
      }),
    );
  }
  throw new Error(`Unexpected controlled path ${parsed.pathname}`);
}

/** Retrieves the real private lifetime client; failure scenarios explicitly disable read retries. */
function PrivateQueries({ children }: Readonly<QueryFixtureProps>) {
  const current = useQueryClient();
  const account = useAccountSession();
  useLayoutEffect(() => {
    session = account;
  }, [account]);
  // Configure this fresh real client before descendant public observers start their first request.
  useQueryFixtureState(() => {
    current.setQueryDefaults([], { retry: false });
    return true;
  });
  useLayoutEffect(() => {
    client = current;
  }, [current]);
  return children;
}

beforeEach(async () => {
  accountProfile = accountResponse({ accountId: firstId });
  jest.replaceProperty(
    proSessionModule,
    "proSession",
    proSessionModule.createProSession(),
  );
  prepareProNativeIO();
  ad = controlledInterstitial();
  mockCreateAd
    .mockReset()
    .mockImplementationOnce(() => ad)
    .mockImplementation(controlledInterstitial);
  privacy = createInstallationAdvertisingPrivacy();
  publicClient = createQueryClient();
  process.env.EXPO_PUBLIC_API_URL = "https://api.example.invalid";
  process.env.EXPO_PUBLIC_AUTH0_DOMAIN = "identity.example.invalid";
  process.env.EXPO_PUBLIC_AUTH0_CLIENT_ID = "test-client";
  jest.mocked(initializeV2Installation).mockResolvedValue(undefined);
  mockAuth0.hasValidCredentials.mockReset().mockResolvedValue(false);
  mockAuth0.getCredentials.mockReset();
  mockFetch.mockReset().mockImplementation(publicReads);
});
afterEach(async () => {
  await cleanup();
  privacy.dispose();
  client?.clear();
  publicClient.clear();
  process.env = { ...environment };
  jest.restoreAllMocks();
});

/** Observes committed access and entitlement state without replacing either owner. */
function ObserveEligibility({ children }: Readonly<QueryFixtureProps>) {
  const current = usePro();
  const { ordinary } = useAccessAdmission();
  useLayoutEffect(() => {
    pro = current;
    admitted = ordinary;
  }, [current, ordinary]);
  return children;
}

/** Mounts production Search and F03 routes with real session, admission and advertising owners. */
async function renderSearch() {
  const result = await renderRouter(
    {
      _layout: SearchJourneyLayout,
      search: SearchScreen,
      "search/(sheets)/filters": SearchFilters,
      "search/(sheets)/choice": SearchFilterChoice,
      "clubs/[clubId]": ClubRoute,
      "teams/[teamId]": TeamRoute,
      "pools/[poolId]": PoolRoute,
    },
    {
      initialUrl: "/search",
      wrapper: ({ children }) => (
        <GestureHandlerRootView>
          <SafeAreaProvider
            initialMetrics={{
              frame: { x: 0, y: 0, width: 390, height: 844 },
              insets: { top: 0, right: 0, bottom: 0, left: 0 },
            }}
          >
            <QueryClientProvider client={publicClient}>
              <ThemeProvider>
                <ApplicationAccessProvider>
                  <AccountSessionProvider>
                    <PrivateQueries>
                      <AccountFeedbackProvider>
                        <AccessAdmissionProvider>
                          <ProProvider>
                            <AdvertisingProvider enabled privacy={privacy}>
                              <ObserveEligibility>
                                {children}
                              </ObserveEligibility>
                            </AdvertisingProvider>
                          </ProProvider>
                        </AccessAdmissionProvider>
                      </AccountFeedbackProvider>
                    </PrivateQueries>
                  </AccountSessionProvider>
                </ApplicationAccessProvider>
              </ThemeProvider>
            </QueryClientProvider>
          </SafeAreaProvider>
        </GestureHandlerRootView>
      ),
    },
  );
  await layoutNativeTabs();
  return result;
}

it("dismisses the keyboard and keeps edits local through choice selection and Back", async () => {
  // Given
  const user = userEvent.setup();
  await renderSearch();
  await user.paste(screen.getByLabelText("Rechercher"), "Volley");
  await screen.findByLabelText("Résultats de recherche");
  const dismiss = jest.spyOn(Keyboard, "dismiss").mockImplementation(() => {});

  // When
  await user.press(
    screen.getByRole("button", { name: "Filtres", selected: false }),
  );

  // Then
  expect(dismiss).toHaveBeenCalled();
  expect(
    await screen.findByRole("button", { name: "Saison" }),
  ).toHaveAccessibilityValue({ text: season.label });

  // When
  await user.press(screen.getByRole("button", { name: "Genre" }));
  await user.press(await screen.findByRole("radio", { name: "Féminin" }));
  await user.press(screen.getByRole("button", { name: "Format" }));
  await user.press(await screen.findByRole("radio", { name: "6 × 6" }));
  await user.press(screen.getByRole("button", { name: "Division" }));
  await user.press(await screen.findByRole("radio", { name: "Nationale" }));
  await user.press(screen.getByRole("button", { name: "Format" }));
  await user.press(await screen.findByRole("button", { name: "Retour" }));

  // Then
  expect(
    screen.getByRole("button", { name: "Division" }),
  ).toHaveAccessibilityValue({ text: "Nationale" });
  expect(
    screen.getByRole("button", { name: "Genre" }),
  ).toHaveAccessibilityValue({ text: "Féminin" });
  expect(
    screen.getByRole("button", { name: "Format" }),
  ).toHaveAccessibilityValue({ text: "6\u00a0×\u00a06" });
  await user.press(screen.getByRole("button", { name: "Fermer" }));
  expect(
    screen.getByRole("button", { name: "Filtres", selected: false }),
  ).toBeEnabled();
  expect(screen.getByLabelText("Rechercher")).toHaveDisplayValue("Volley");
});

it("searches by club and dismisses the keyboard before opening the exact team without appending its club", async () => {
  // Given: the native keyboard is controlled while Search and sporting navigation remain real.
  const user = userEvent.setup();
  const open = jest.spyOn(privacy, "openSportingDestination");
  await renderSearch();
  await user.press(screen.getByRole("tab", { name: "Équipes" }));
  await user.paste(screen.getByLabelText("Rechercher"), "Club public");
  const results = await screen.findByLabelText("Résultats de recherche");
  const rows = within(results);
  const team = rows.getByRole("link", {
    name: "Volley, Féminin, 6 × 6, 2026/2027",
  });
  expect(rows.queryByText("Club public")).toBeNull();
  expect(
    mockFetch.mock.calls.some(
      ([url]) => new URL(url).searchParams.get("q") === "Club public",
    ),
  ).toBe(true);
  expect(rows.getAllByRole("link")).toHaveLength(1);
  const dismiss = jest.spyOn(Keyboard, "dismiss").mockImplementation(() => {});

  // When
  await user.press(team);

  // Then
  expect(dismiss).toHaveBeenCalledTimes(1);
  expect(open).toHaveBeenCalledTimes(1);
  expect(dismiss.mock.invocationCallOrder[0]).toBeLessThan(
    open.mock.invocationCallOrder[0],
  );
  expect(screen).toHavePathname(`/teams/${firstId}`);
  expect(await screen.findByText("Selected team")).toBeOnTheScreen();
});

it.each(["network", "schema", "http"])(
  "retains namesakes after %s append failure and retries the same cursor before reaching a real end",
  async (failure) => {
    // Given
    const pending = Promise.withResolvers<Response>();
    mockFetch.mockImplementation((url: string) =>
      new URL(url).searchParams.has("cursor")
        ? pending.promise
        : publicReads(url),
    );
    const user = userEvent.setup();
    await renderSearch();
    await user.press(screen.getByRole("tab", { name: "Clubs" }));
    await user.paste(screen.getByLabelText("Rechercher"), "Volley");
    await screen.findByText("Niort");
    const queryKey = createDiscoveryContext("club", { q: "Volley" }).queryKey;
    const accepted = client.getQueryData<InfiniteData<DiscoveryPage>>(queryKey);

    // When
    await fireEvent(
      screen.getByLabelText("Résultats de recherche"),
      "endReached",
    );

    // Then
    expect(
      await screen.findByRole("progressbar", {
        name: "Chargement de la suite…",
        busy: true,
      }),
    ).toBeOnTheScreen();
    expect(screen.getByText("Niort")).toBeOnTheScreen();
    expect(
      screen.getByRole("header", { name: "2 résultats chargés" }),
    ).toBeOnTheScreen();

    // When
    await fireEvent(
      screen.getByLabelText("Résultats de recherche"),
      "endReached",
    );
    expect(
      mockFetch.mock.calls.filter(([url]) =>
        new URL(String(url)).searchParams.has("cursor"),
      ),
    ).toHaveLength(1);
    await act(async () => {
      if (failure === "network") {
        pending.reject(new TypeError("private transport diagnostic"));
      } else if (failure === "schema") {
        pending.resolve(
          Response.json({ clubs: [{ club: { id: firstId, name: 42 } }] }),
        );
      } else {
        pending.resolve(Response.json({ status: 500 }, { status: 500 }));
      }
    });
    // Then: the compact error preserves the accepted native list and controls.
    await screen.findByText("Une erreur est survenue.");
    expect(screen.queryByRole("alert")).toBeNull();
    const retry = screen.getByRole("button", { name: "Réessayer" });
    expect(screen.queryByText("Veuillez réessayer plus tard.")).toBeNull();
    const list = screen.getByLabelText("Résultats de recherche");
    expect(screen.getByText("Niort")).toBeOnTheScreen();
    expect(screen.getByText("Lyon")).toBeOnTheScreen();
    expect(
      screen.getByRole("header", { name: "2 résultats chargés" }),
    ).toBeOnTheScreen();
    expect(screen.getByDisplayValue("Volley")).toBeOnTheScreen();
    expect(
      screen.getByRole("button", { name: "Effacer la recherche" }),
    ).toBeEnabled();
    expect(
      screen.getByRole("tab", { name: "Clubs", selected: true }),
    ).toBeOnTheScreen();
    expect(client.getQueryData(queryKey)).toEqual(accepted);
    expect(
      screen.queryByText(/Fin des résultats|private transport diagnostic/),
    ).not.toBeOnTheScreen();
    const recovery = Promise.withResolvers<Response>();
    mockFetch.mockImplementation((url: string) =>
      new URL(url).searchParams.has("cursor")
        ? recovery.promise
        : publicReads(url),
    );

    // When
    await user.press(retry);

    // Then: explicit Retry preserves the list and scopes progress to its continuation.
    expect(screen.getByLabelText("Résultats de recherche")).toBe(list);
    expect(screen.getByText("Niort")).toBeOnTheScreen();
    expect(
      screen.getByRole("progressbar", { name: "Chargement de la suite…" }),
    ).toBeOnTheScreen();
    expect(client.getQueryData(queryKey)).toEqual(accepted);
    await fireEvent(list, "endReached");
    expect(
      mockFetch.mock.calls
        .filter(([url]) => new URL(String(url)).searchParams.has("cursor"))
        .map(([url]) => new URL(String(url)).searchParams.get("cursor")),
    ).toEqual(["next", "next"]);

    // When: a successful continuation accepts changed namesakes and genuine exhaustion.
    await act(() =>
      recovery.resolve(
        Response.json({
          clubs: [
            { club: { id: firstId.toUpperCase(), name: "Volley actuel" } },
            {
              club: {
                id: "cccccccc-0000-4000-8000-000000000003",
                name: "Volley",
              },
              city: "Tours",
            },
          ],
        }),
      ),
    );

    // Then
    expect(
      await screen.findByRole("header", { name: "3 résultats chargés" }),
    ).toBeOnTheScreen();
    expect(screen.getByText("Volley actuel")).toBeOnTheScreen();
    expect(screen.getByText("Niort")).toBeOnTheScreen();
    expect(screen.getByText("Tours")).toBeOnTheScreen();
    expect(screen.queryByText("Lyon")).not.toBeOnTheScreen();
    expect(
      screen.queryByRole("button", { name: /Réessayer/ }),
    ).not.toBeOnTheScreen();
    expect(screen.queryByRole("alert")).toBeNull();
    expect(
      client.getQueryData<InfiniteData<DiscoveryPage>>(queryKey)?.pageParams,
    ).toEqual([undefined, "next"]);
    const completedAttempts = mockFetch.mock.calls.length;
    await fireEvent(
      screen.getByLabelText("Résultats de recherche"),
      "endReached",
    );
    expect(mockFetch).toHaveBeenCalledTimes(completedAttempts);
    expect(
      mockFetch.mock.calls
        .filter(([url]) => new URL(String(url)).searchParams.has("cursor"))
        .map(([url]) => new URL(String(url)).searchParams.get("cursor")),
    ).toEqual(["next", "next"]);
    expect(
      client.getQueryCache().findAll({
        predicate: (query) =>
          ["/clubs", "/teams", "/pools"].includes(String(query.queryKey[0])) &&
          query.state.data !== undefined,
      }),
    ).toHaveLength(1);
    expect(
      screen.queryByText(/Fin des résultats|sur 3|3 résultats au total/),
    ).not.toBeOnTheScreen();
    expect(
      screen.queryByLabelText("Actualiser les données"),
    ).not.toBeOnTheScreen();
  },
);

it.each(["criteria", "tab"])(
  "does not announce an obsolete continuation after changing %s",
  async (change) => {
    // Given: HTTP is delayed while the real Query observer and native tab owner change scope.
    const pending = Promise.withResolvers<Response>();
    mockFetch.mockImplementation((url: string) =>
      new URL(url).searchParams.has("cursor")
        ? pending.promise
        : publicReads(url),
    );
    const user = userEvent.setup();
    await renderSearch();
    await user.press(screen.getByRole("tab", { name: "Clubs" }));
    await user.paste(screen.getByLabelText("Rechercher"), "Volley");
    await screen.findByText("Niort");
    await fireEvent(
      screen.getByLabelText("Résultats de recherche"),
      "endReached",
    );
    await screen.findByRole("progressbar", {
      name: "Chargement de la suite…",
      busy: true,
    });

    // When
    if (change === "criteria") {
      await user.clear(screen.getByLabelText("Rechercher"));
      await user.paste(screen.getByLabelText("Rechercher"), "Eagles");
      await screen.findByText("Niort");
    } else {
      await user.press(screen.getByRole("tab", { name: "Équipes" }));
      await screen.findByLabelText("Volley, Féminin, 6 × 6, 2026/2027");
    }
    await act(async () =>
      pending.resolve(Response.json({ status: 500 }, { status: 500 })),
    );

    // Then
    expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
    expect(
      screen.queryByRole("button", { name: "Réessayer" }),
    ).not.toBeOnTheScreen();
    expect(screen.getByLabelText("Rechercher")).toHaveDisplayValue(
      change === "criteria" ? "Eagles" : "Volley",
    );
  },
);

it.each([
  { index: 0, id: firstId },
  { index: 1, id: secondId },
])(
  "opens the exact UUID of identical club row $index and retains the list on Back",
  async ({ index, id }) => {
    // Given
    mockFetch.mockImplementation(async (url: string) => {
      const path = new URL(url).pathname;
      if (path === "/clubs") {
        return Response.json({
          clubs: [firstId, secondId].map((clubId) => ({
            club: { id: clubId, name: "Volley" },
          })),
        });
      }
      if (path === `/clubs/${id}`) {
        return Response.json({
          club: { id, name: "Club sélectionné" },
          contacts: {},
          seasons: [],
        });
      }
      return publicReads(url);
    });
    const user = userEvent.setup();
    await renderSearch();
    await user.press(screen.getByRole("tab", { name: "Clubs" }));
    await user.paste(screen.getByLabelText("Rechercher"), "Volley");
    const results = await screen.findByLabelText("Résultats de recherche");
    const links = within(results).getAllByRole("link", { name: "Volley" });
    expect(links).toHaveLength(2);
    const queryKey = createDiscoveryContext("club", { q: "Volley" }).queryKey;
    const accepted = client.getQueryData<InfiniteData<DiscoveryPage>>(queryKey);

    // When
    await user.press(links[index]);
    await screen.findByText("Club sélectionné");

    // Then
    expect(screen).toHavePathname(`/clubs/${id}`);

    // When
    mockFetch.mockClear();
    await act(async () => router.back());

    // Then
    expect(
      await screen.findByRole("tab", { name: "Clubs", selected: true }),
    ).toBeOnTheScreen();
    expect(screen.getByLabelText("Rechercher")).toHaveDisplayValue("Volley");
    expect(screen.getAllByRole("link", { name: "Volley" })).toHaveLength(2);
    expect(
      screen.getByRole("header", { name: "2 résultats chargés" }),
    ).toBeOnTheScreen();
    expect(client.getQueryData(queryKey)).toEqual(accepted);
    expect(mockFetch).not.toHaveBeenCalled();
  },
);

it.each(["hidden", "network"])(
  "lets F03 distinguish %s while retaining the Search visit",
  async (outcome) => {
    // Given: the real UUID route has accepted current content before the next F03 read fails.
    const user = userEvent.setup();
    await renderSearch();
    await user.press(screen.getByRole("tab", { name: "Clubs" }));
    await user.paste(screen.getByLabelText("Rechercher"), "Volley");
    await screen.findByText("Niort");
    await user.press(screen.getByRole("link", { name: "Volley, Niort" }));
    await screen.findByText("Volley Niort");
    mockFetch.mockImplementation((url: string) => {
      if (new URL(url).pathname.endsWith(`/clubs/${secondId}`)) {
        return outcome === "hidden"
          ? Promise.resolve(Response.json({ status: 404 }, { status: 404 }))
          : Promise.reject(new TypeError("private failure"));
      }
      return publicReads(url);
    });

    // When
    await act(async () =>
      client.refetchQueries({
        predicate: (query) => query.queryKey.includes(`/clubs/${secondId}`),
      }),
    );

    // Then: an established refusal removes content, uncertainty retains it; no similar target opens.
    if (outcome === "hidden") {
      expect(await screen.findByRole("alert")).toHaveTextContent(
        "Oups, une erreur est survenue",
      );
      expect(screen.queryByText("Volley Niort")).not.toBeOnTheScreen();
    } else {
      expect(screen.getByText("Volley Niort")).toBeOnTheScreen();
    }
    expect(screen.queryByText("private failure")).not.toBeOnTheScreen();
    expect(screen).toHavePathname(`/clubs/${secondId}`);
    await act(async () => router.back());
    expect(await screen.findByText("Lyon")).toBeOnTheScreen();
    if (outcome === "network") {
      expect(screen.getByText("Niort")).toBeOnTheScreen();
    }
    expect(
      screen.getByRole("tab", { name: "Clubs", selected: true }),
    ).toBeOnTheScreen();
    expect(screen.getByLabelText("Rechercher")).toHaveDisplayValue("Volley");
  },
);

async function prepareClubSearch() {
  const user = userEvent.setup();
  await renderSearch();
  await waitFor(() => expect(mockCreateAd).toHaveBeenCalledTimes(1));
  await act(async () => ad.emit(AdEventType.LOADED));
  await user.press(screen.getByRole("tab", { name: "Clubs" }));
  await user.paste(screen.getByLabelText("Rechercher"), "Volley");
  return user;
}

it.each([
  ["Équipes", "Volley, Féminin, 6 × 6, 2026/2027", "teams", "Selected team"],
  ["Poules", "Poule A, 2026/2027", "pools", "Selected pool"],
])(
  "opens the exact %s UUID from an example row",
  async (tab, label, path, title) => {
    // Given
    const user = userEvent.setup();
    await renderSearch();
    await user.press(screen.getByRole("tab", { name: tab }));

    // When
    await user.press(await screen.findByRole("link", { name: label }));

    // Then
    expect(screen).toHavePathname(`/${path}/${firstId}`);
    // Measure the real sporting pager while initial composition still hides its scenes.
    await screen.findAllByRole("tab", {
      name: "À venir",
      includeHiddenElements: true,
    });
    await layoutNativeTabs();
    expect(await screen.findByText(title)).toBeOnTheScreen();
  },
);

it("shows the ad on the first row opening and releases only the selected namesake", async () => {
  // Given
  const user = await prepareClubSearch();

  // When: tab, filter sheet, criteria, scrolling and owner reread are ordinary search actions.
  await user.press(screen.getByRole("tab", { name: "Équipes" }));
  await user.press(screen.getByRole("button", { name: "Filtres" }));
  await user.press(
    screen.getByRole("button", { name: "Appliquer les filtres" }),
  );
  await user.press(screen.getByRole("tab", { name: "Clubs" }));
  await user.clear(screen.getByLabelText("Rechercher"));
  await user.paste(screen.getByLabelText("Rechercher"), "Volley");
  await fireEvent(
    await screen.findByLabelText("Résultats de recherche"),
    "scroll",
    {
      nativeEvent: {
        contentOffset: { x: 0, y: 200 },
        contentSize: { width: 390, height: 1200 },
        layoutMeasurement: { width: 390, height: 844 },
      },
    },
  );
  await act(async () =>
    client.refetchQueries({ queryKey: ["/clubs"], type: "active" }),
  );
  expect(ad.show).not.toHaveBeenCalled();
  const link = await screen.findByRole("link", { name: "Volley, Niort" });
  await user.press(link);
  await user.press(link);
  await user.press(screen.getByRole("link", { name: "Volley, Lyon" }));

  // Then
  expect(ad.show).toHaveBeenCalledTimes(1);
  expect(screen).toHavePathname("/search");
  await act(async () => {
    ad.emit(AdEventType.OPENED);
    ad.emit(AdEventType.CLOSED);
  });
  expect(screen).toHavePathname(`/clubs/${secondId}`);
  expect(await screen.findByText("Volley Niort")).toBeOnTheScreen();
  await act(async () => router.back());
  expect(screen).toHavePathname("/search");
  expect(screen.getByLabelText("Rechercher")).toHaveDisplayValue("Volley");
});

it.each(["show rejection", "native error"])(
  "releases the selected F03 target after %s",
  async (failure) => {
    // Given
    const user = await prepareClubSearch();
    if (failure === "show rejection") {
      ad.show.mockRejectedValueOnce(new Error("Synthetic SDK failure"));
    }

    // When
    await user.press(screen.getByRole("link", { name: "Volley, Niort" }));
    if (failure === "native error") {
      await act(async () => ad.emit(AdEventType.ERROR));
    }
    await screen.findByText("Volley Niort");
    await act(async () => ad.emit(AdEventType.CLOSED));

    // Then
    expect(ad.show).toHaveBeenCalledTimes(1);
    expect(screen).toHavePathname(`/clubs/${secondId}`);
    expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
    await act(async () => router.back());
    expect(screen).toHavePathname("/search");
  },
);

it.each([
  ["tab", "presenting"],
  ["route", "presenting"],
  ["principal", "presenting"],
  ["admission", "presenting"],
  ["admission", "prepared"],
] as const)(
  "abandons the search interstitial after losing its current %s while %s",
  async (change, adState) => {
    // Given
    const user = await prepareClubSearch();
    if (adState === "presenting") {
      await user.press(screen.getByRole("link", { name: "Volley, Niort" }));
      expect(ad.show).toHaveBeenCalledTimes(1);
      await act(async () => ad.emit(AdEventType.OPENED));
    }

    // When
    if (change === "tab") {
      await user.press(screen.getByRole("tab", { name: "Équipes" }));
    } else if (change === "route") {
      await act(async () => router.push("/search/filters"));
    } else if (change === "principal") {
      await act(async () => {
        accountProfile = accountResponse({
          accountId: firstId,
        });
        mockAuth0.webAuth.mockResolvedValue(credentialsFor(`auth0|${firstId}`));
        mockAuth0.getCredentials.mockResolvedValue(
          credentialsFor(`auth0|${firstId}`),
        );
        mockAuth0.saveCredentials.mockResolvedValue();
        await session.signIn("https://api.example.invalid");
      });
    } else {
      const access = applicationAccessResponse();
      access.maintenance = {
        active: true,
        message: null,
        imageUrl: null,
      };
      mockFetch.mockImplementation((url: string) =>
        new URL(url).pathname.endsWith("/application-access")
          ? Promise.resolve(Response.json(access))
          : publicReads(url),
      );
      await act(async () => publicClient.refetchQueries());
      await waitFor(() => expect(admitted).toBe(false));
    }
    if (adState === "presenting") {
      await act(async () => ad.emit(AdEventType.CLOSED));
    }

    // Then
    expect(screen).not.toHavePathname(`/clubs/${secondId}`);
    expect(screen.queryByText("Volley Niort")).not.toBeOnTheScreen();
    expect(ad.destroy).toHaveBeenCalledTimes(1);
    expect(ad.show).toHaveBeenCalledTimes(adState === "presenting" ? 1 : 0);
    if (change === "admission") {
      expect(mockCreateAd).toHaveBeenCalledTimes(1);
    }
  },
);

it.each(["inactive", "active", "unavailable"])(
  "keeps public row navigation available with current %s Pro rights",
  async (status) => {
    // Given: authenticated native identity and actual F09 state, with only store I/O controlled.
    mockAuth0.hasValidCredentials.mockResolvedValue(true);
    mockAuth0.getCredentials.mockResolvedValue(
      credentialsFor("auth0|synthetic"),
    );
    const info = customerInfo({
      active: status === "active" ? { "Blockout Pro": entitlement() } : {},
      all: {},
      verification: mockPurchases.VERIFICATION_RESULT.NOT_REQUESTED,
    });
    mockPurchases.logIn.mockResolvedValue({
      customerInfo: info,
      created: false,
    });
    if (status === "unavailable") {
      mockPurchases.getCustomerInfo.mockRejectedValue(
        new Error("Synthetic store outage"),
      );
    } else {
      mockPurchases.getCustomerInfo.mockResolvedValue(info);
    }
    const user = userEvent.setup();
    await renderSearch();
    await waitFor(() => expect(pro.state.status).toBe(status));
    if (status === "inactive") {
      await waitFor(() => expect(mockCreateAd).toHaveBeenCalledTimes(1));
      await act(async () => ad.emit(AdEventType.LOADED));
    }
    await user.press(screen.getByRole("tab", { name: "Clubs" }));

    // When
    for (let index = 0; index < 10; index++) {
      await user.press(
        await screen.findByRole("link", { name: "Volley, Niort" }),
      );
      if (index === 0 && status === "inactive") {
        expect(ad.show).toHaveBeenCalledTimes(1);
        await act(async () => {
          ad.emit(AdEventType.OPENED);
          ad.emit(AdEventType.CLOSED);
        });
      }
      await screen.findByText("Volley Niort");
      await act(async () => router.back());
    }

    // Then
    expect(screen).toHavePathname("/search");
    expect(ad.show).toHaveBeenCalledTimes(status === "inactive" ? 1 : 0);
  },
);
