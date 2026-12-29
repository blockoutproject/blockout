import { AdvertisingProviders } from "@/features/advertising/test-support/advertising-providers";
import {
  useLayoutEffect,
  useState as useQueryFixtureState,
  type PropsWithChildren as QueryFixtureProps,
} from "react";
import {
  QueryClientProvider,
  useQueryClient,
  type QueryClient,
} from "@tanstack/react-query";
import { layoutNativeTabs } from "@/shared/native/test-support/tab-view-native";
import { GestureHandlerRootView } from "react-native-gesture-handler";
import { SafeAreaProvider } from "react-native-safe-area-context";
import { router } from "expo-router";
import { Text } from "react-native";
import { renderRouter } from "expo-router/testing-library";
import { SearchJourneyLayout } from "../test-support/search-journey-layout";
import { SearchFilters } from "../components/search-filters";
import { SearchFilterChoice } from "../components/search-filter-choice";
import { AccountFeedbackProvider } from "@/features/accounts/test-support/account-feedback-provider";
import type { SportingSearchOptionsResponse } from "../../../../.generated/schemas/index.zod";
import {
  cleanup,
  act,
  screen,
  userEvent,
  waitFor,
} from "@testing-library/react-native";
import { SearchScreen } from "../screens/search-screen";
import { createQueryClient } from "@/shared/query/query-client";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { AccountSessionProvider } from "@/features/accounts/session/account-session-provider";
import { mockAuth0 } from "@/features/accounts/test-support/native-auth0";
import { initializeV2Installation } from "@/features/onboarding/initialize-v2-installation";
import { ApplicationAccessProvider } from "@/features/access/queries/use-application-access";
import { applicationAccessResponse } from "@/shared/api/test-support/application-access";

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
jest.mock("@sentry/react-native", () => ({ captureException: jest.fn() }));
jest.mock("expo/fetch", () => ({
  fetch: (...args: unknown[]) => mockFetch(...args),
}));
const mockFetch = jest.fn();
const environment = { ...process.env };
const firstId = "00000000-0000-4000-8000-000000000001";
const secondId = "00000000-0000-4000-8000-000000000002";
const season = { id: firstId, label: "2026/2027", startYear: 2026 };
const oldSeason = { id: secondId, label: "2018/2019", startYear: 2018 };
const futureSeason = {
  id: "00000000-0000-4000-8000-000000000003",
  label: "2040/2041",
  startYear: 2040,
};
const division = {
  id: "00000000-0000-4000-8000-000000000004",
  name: "Nationale",
  color: "#112233",
  gradient: null,
};
let seasons: SportingSearchOptionsResponse["seasons"];
let divisions: SportingSearchOptionsResponse["divisions"];
let formats: SportingSearchOptionsResponse["formats"];
let genders: SportingSearchOptionsResponse["genders"];
let choicesFail: boolean;
let client: QueryClient;
let publicClient = createQueryClient();

/** Controls HTTP only; generation, response validation, Query, session and admission stay real. */
function publicReads(url: string): Promise<Response> {
  const { pathname: path, searchParams } = new URL(url);
  if (path.endsWith("/application-access")) {
    return Promise.resolve(Response.json(applicationAccessResponse()));
  }
  if (path.endsWith("/sporting-search-options")) {
    return Promise.resolve(
      choicesFail
        ? Response.json({ status: 503 }, { status: 503 })
        : Response.json({
            resourceType: searchParams.get("resourceType"),
            seasons,
            divisions,
            formats,
            genders,
          }),
    );
  }
  if (path.endsWith("/clubs")) {
    return Promise.resolve(
      Response.json({
        clubs: [
          { club: { id: firstId, name: "Volley" }, city: "Lyon" },
          { club: { id: secondId, name: "Volley" }, city: "Niort" },
        ],
      }),
    );
  }
  if (path.endsWith("/teams")) {
    return Promise.resolve(
      Response.json({
        teams: [
          {
            team: { id: firstId, name: "Volley professionnel" },
            season:
              searchParams.get("seasonId") === oldSeason.id
                ? oldSeason
                : season,
            classification: {
              division: searchParams.has("divisionId") ? division : undefined,
              format: searchParams.get("format") ?? "6x6",
              gender: "female",
            },
            professional: true,
          },
        ],
      }),
    );
  }
  if (path.endsWith("/pools")) {
    return Promise.resolve(
      Response.json({
        pools: [
          {
            pool: { id: firstId, name: "Poule A" },
            season,
            classification: {},
            competitionName: "Championnat public",
            phaseName: "Phase finale",
          },
        ],
      }),
    );
  }
  throw new Error(`Unexpected controlled request ${path}`);
}

/** Retrieves the real private lifetime client; failure scenarios explicitly disable read retries. */
function PrivateQueries({ children }: Readonly<QueryFixtureProps>) {
  const current = useQueryClient();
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

beforeEach(() => {
  publicClient = createQueryClient();
  seasons = [season, oldSeason];
  divisions = [division];
  formats = ["6x6", "4x4", "2x2"];
  genders = ["female", "male", "mixed"];
  choicesFail = false;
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
  client?.clear();
  publicClient.clear();
  process.env = { ...environment };
  jest.restoreAllMocks();
});

/** Mounts real query/session owners and the production Search sheet groups with controlled HTTP/native I/O. */
async function renderSearch() {
  await renderRouter(
    {
      _layout: SearchJourneyLayout,
      search: SearchScreen,
      "search/(sheets)/filters": SearchFilters,
      "search/(sheets)/choice": SearchFilterChoice,
      detail: () => <Text>Controlled detail destination</Text>,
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
                        <AdvertisingProviders>{children}</AdvertisingProviders>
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
}

function lastSearchParams(path: "/teams" | "/pools" | "/clubs") {
  const read = mockFetch.mock.calls
    .map(([url]) => new URL(String(url)))
    .findLast((url) => url.pathname === path);
  return read && Object.fromEntries(read.searchParams);
}

/** Drives the real nested route and single-choice draft, without replacing form or query behavior. */
async function choose(label: string, value: string) {
  const user = userEvent.setup();
  await user.press(await screen.findByRole("button", { name: label }));
  await user.press(await screen.findByRole("radio", { name: value }));
}

/** Opens the current tab's draft and waits for the generated catalogue to be accepted. */
async function openFilters(state?: { selected: boolean }) {
  const user = userEvent.setup();
  await user.press(
    await screen.findByRole("button", { name: "Filtres", ...state }),
  );
  await screen.findByRole("button", { name: "Saison" });
}

/** Accepts the editable draft through the visible action. */
async function applyFilters() {
  await userEvent
    .setup()
    .press(screen.getByRole("button", { name: "Appliquer les filtres" }));
}

it("waits for the initial catalogue before offering a season or requesting teams", async () => {
  // Given
  const user = userEvent.setup();
  const options = Promise.withResolvers<void>();
  mockFetch.mockImplementation((url: string) =>
    new URL(url).pathname.endsWith("/sporting-search-options")
      ? options.promise.then(() => publicReads(url))
      : publicReads(url),
  );
  await renderSearch();
  await user.paste(screen.getByLabelText("Rechercher"), "Volley");

  // When
  await user.press(
    screen.getByRole("button", { name: "Filtres", selected: false }),
  );

  // Then
  expect(screen.queryByRole("button", { name: "Saison" })).toBeNull();
  expect(screen.queryByText("Toutes les saisons")).toBeNull();
  expect(lastSearchParams("/teams")).toBeUndefined();

  // When
  await act(() => options.resolve());

  // Then
  expect(
    await screen.findByRole("button", { name: "Saison" }),
  ).toHaveAccessibilityValue({ text: season.label });
  await applyFilters();
  await screen.findByText("Volley professionnel");
  expect(lastSearchParams("/teams")).toEqual({
    q: "Volley",
    seasonId: season.id,
  });
  expect(
    screen.getByRole("button", { name: "Filtres", selected: false }),
  ).toBeEnabled();
});

it("opens sporting filters and accepts a season while native account restoration is pending", async () => {
  // Given
  const restoration = Promise.withResolvers<boolean>();
  mockAuth0.hasValidCredentials.mockReturnValue(restoration.promise);
  try {
    await renderSearch();

    // When
    await openFilters();
    await choose("Saison", oldSeason.label);

    // Then
    expect(
      screen.getByRole("header", { name: "Filtrer les équipes" }),
    ).toBeVisible();
    expect(
      screen.getByRole("button", { name: "Saison" }),
    ).toHaveAccessibilityValue({ text: oldSeason.label });
  } finally {
    await act(async () => restoration.resolve(false));
  }
});

it("retains independent team and pool criteria through Clubs with shared text", async () => {
  // Given
  const user = userEvent.setup();
  await renderSearch();
  await user.paste(await screen.findByLabelText("Rechercher"), "Volley");
  await openFilters({ selected: false });
  await choose("Genre", "Féminin");
  await choose("Saison", oldSeason.label);
  await choose("Division", division.name);
  await choose("Format", "4 × 4");
  await applyFilters();
  expect(
    await screen.findByRole("link", {
      name: "Volley professionnel, Nationale, Féminin, 4 × 4, 2018/2019",
    }),
  ).toBeOnTheScreen();
  expect(
    screen.getByRole("button", { name: "Filtres", selected: true }),
  ).toBeEnabled();

  // When
  await user.press(screen.getByRole("tab", { name: "Poules" }));
  await openFilters({ selected: false });
  await choose("Genre", "Masculin");
  await applyFilters();
  expect(
    screen.getByRole("button", { name: "Filtres", selected: true }),
  ).toBeEnabled();
  await waitFor(() =>
    expect(lastSearchParams("/pools")).toEqual({
      q: "Volley",
      seasonId: season.id,
      gender: "male",
    }),
  );
  await user.press(screen.getByRole("tab", { name: "Clubs" }));
  await screen.findByText("Lyon");
  expect(screen.queryByRole("button", { name: "Filtres" })).toBeNull();
  expect(lastSearchParams("/clubs")).toEqual({ q: "Volley" });
  await user.press(screen.getByRole("tab", { name: "Équipes" }));
  await openFilters({ selected: true });

  // Then
  expect(
    screen.getByRole("button", { name: "Genre" }),
  ).toHaveAccessibilityValue({ text: "Féminin" });
  expect(
    screen.getByRole("button", { name: "Saison" }),
  ).toHaveAccessibilityValue({ text: oldSeason.label });
  expect(lastSearchParams("/teams")).toEqual({
    q: "Volley",
    seasonId: oldSeason.id,
    divisionId: division.id,
    format: "4x4",
    gender: "female",
  });

  // When
  await user.press(
    screen.getByRole("button", { name: "Réinitialiser les filtres" }),
  );
  await applyFilters();

  // Then
  expect(
    screen.getByRole("button", { name: "Filtres", selected: false }),
  ).toBeEnabled();
  expect(screen.getByDisplayValue("Volley")).toBeVisible();
  await user.press(screen.getByRole("tab", { name: "Poules" }));
  await openFilters({ selected: true });
  expect(
    screen.getByRole("button", { name: "Genre" }),
  ).toHaveAccessibilityValue({ text: "Masculin" });
});

it("discards a closed draft and resets to the newest currently offered season only when applied", async () => {
  // Given
  const user = userEvent.setup();
  await renderSearch();
  await openFilters();
  await choose("Saison", oldSeason.label);
  await applyFilters();
  seasons = [futureSeason, season, oldSeason];

  // When
  await openFilters();
  await waitFor(() =>
    expect(
      screen.getByRole("button", { name: "Saison" }),
    ).toHaveAccessibilityValue({ text: oldSeason.label }),
  );
  await user.press(
    screen.getByRole("button", { name: "Réinitialiser les filtres" }),
  );
  expect(
    screen.getByRole("button", { name: "Saison" }),
  ).toHaveAccessibilityValue({ text: futureSeason.label });
  await user.press(screen.getByRole("button", { name: "Fermer" }));
  await openFilters({ selected: true });

  // Then
  expect(
    screen.getByRole("button", { name: "Saison" }),
  ).toHaveAccessibilityValue({ text: oldSeason.label });
  await user.press(
    screen.getByRole("button", { name: "Réinitialiser les filtres" }),
  );
  await applyFilters();
  await openFilters({ selected: false });
  expect(
    screen.getByRole("button", { name: "Saison" }),
  ).toHaveAccessibilityValue({ text: futureSeason.label });
});

it("reconciles unavailable choices after success while failed catalogue reads preserve selections", async () => {
  // Given
  const user = userEvent.setup();
  await renderSearch();
  await openFilters();
  await choose("Saison", oldSeason.label);
  await choose("Division", division.name);
  await choose("Format", "4 × 4");
  await choose("Genre", "Mixte");
  await applyFilters();
  seasons = [];
  divisions = [];
  formats = ["6x6"];
  genders = ["female"];
  choicesFail = true;

  // When the catalogue fails, the four choices still apply to the next search.
  await user.press(
    screen.getByRole("button", { name: "Filtres", selected: true }),
  );
  expect(await screen.findByRole("alert")).toBeVisible();
  expect(screen.queryByRole("button", { name: "Saison" })).toBeNull();
  expect(
    screen.queryByRole("button", { name: "Appliquer les filtres" }),
  ).toBeNull();
  await user.press(screen.getByRole("button", { name: "Fermer" }));
  await user.paste(screen.getByLabelText("Rechercher"), "Volley");
  await waitFor(() =>
    expect(lastSearchParams("/teams")).toEqual({
      q: "Volley",
      seasonId: oldSeason.id,
      divisionId: division.id,
      format: "4x4",
      gender: "mixed",
    }),
  );

  // Then only a successful read removes the unavailable choices.
  choicesFail = false;
  await openFilters();
  expect(
    screen.getByRole("button", { name: "Saison" }),
  ).toHaveAccessibilityValue({ text: "Toutes les saisons" });
  expect(
    screen.getByRole("button", { name: "Division" }),
  ).toHaveAccessibilityValue({ text: "Tout afficher" });
  await user.press(screen.getByRole("button", { name: "Fermer" }));
  await waitFor(() =>
    expect(lastSearchParams("/teams")).toEqual({ q: "Volley" }),
  );
});

it.each([false, true])(
  "keeps the same valued implicit or explicit season when a newer one appears: %s",
  async (explicit) => {
    // Given
    const user = userEvent.setup();
    await renderSearch();
    await openFilters();
    await waitFor(() =>
      expect(
        screen.getByRole("button", { name: "Saison" }),
      ).toHaveAccessibilityValue({ text: season.label }),
    );
    if (explicit) {
      await choose("Saison", season.label);
    }
    await applyFilters();
    seasons = [futureSeason, season, oldSeason];

    // When
    await openFilters({ selected: false });
    await choose("Saison", futureSeason.label);
    await user.press(screen.getByRole("button", { name: "Fermer" }));
    await openFilters({ selected: true });

    // Then
    expect(
      screen.getByRole("button", { name: "Saison" }),
    ).toHaveAccessibilityValue({ text: season.label });
  },
);

it.each(["success", "failure"])(
  "keeps a cached All seasons %s out of a new visit awaiting its default",
  async (previous) => {
    // Given
    const user = userEvent.setup();
    await renderSearch();
    await openFilters();
    await choose("Saison", "Toutes les saisons");
    await applyFilters();
    expect(
      screen.getByRole("button", { name: "Filtres", selected: true }),
    ).toBeEnabled();
    if (previous === "failure") {
      mockFetch.mockImplementation((url: string) =>
        new URL(url).searchParams.get("q") === "Volley"
          ? Promise.reject(new TypeError("offline"))
          : publicReads(url),
      );
    }
    await user.paste(screen.getByLabelText("Rechercher"), "Volley");
    if (previous === "failure") {
      await screen.findByRole("alert");
    } else {
      await screen.findByRole("header", { name: "1 résultat chargé" });
    }
    expect(lastSearchParams("/teams")).toEqual({ q: "Volley" });
    await act(() => router.replace("/detail"));
    await screen.findByText("Controlled detail destination");
    seasons = [futureSeason, season, oldSeason];
    const options = Promise.withResolvers<void>();
    mockFetch.mockImplementation((url: string) =>
      new URL(url).pathname.endsWith("/sporting-search-options")
        ? options.promise.then(() => publicReads(url))
        : publicReads(url),
    );

    // When
    await act(() => router.push("/search"));
    await layoutNativeTabs();
    await user.paste(screen.getByLabelText("Rechercher"), "Volley");

    // Then
    expect(screen.getByRole("header", { name: "Résultats" })).toBeVisible();
    expect(
      screen.getByRole("button", { name: "Filtres", selected: false }),
    ).toBeEnabled();

    // When
    await act(() => options.resolve());

    // Then
    await screen.findByText("Volley professionnel");
    expect(lastSearchParams("/teams")).toEqual({
      q: "Volley",
      seasonId: futureSeason.id,
    });
    await openFilters({ selected: false });
    expect(
      screen.getByRole("button", { name: "Saison" }),
    ).toHaveAccessibilityValue({ text: futureSeason.label });
  },
);

it("does not relax a strict empty combination or retain another tab's obsolete text results", async () => {
  // Given
  const user = userEvent.setup();
  await renderSearch();
  await user.paste(await screen.findByLabelText("Rechercher"), "Volley");
  await screen.findByText("Volley professionnel");
  await openFilters();
  await choose("Genre", "Féminin");
  await applyFilters();
  mockFetch.mockImplementation((url) =>
    new URL(String(url)).pathname.endsWith("/teams")
      ? Promise.resolve(Response.json({ teams: [] }))
      : publicReads(url),
  );

  // When
  await user.press(screen.getByRole("tab", { name: "Clubs" }));
  await user.clear(screen.getByLabelText("Rechercher"));
  await user.paste(screen.getByLabelText("Rechercher"), "Absent");
  await user.press(screen.getByRole("tab", { name: "Équipes" }));
  await screen.findByText("Aucun résultat pour ces critères");
  await openFilters({ selected: true });

  // Then
  expect(
    screen.getByRole("button", { name: "Genre" }),
  ).toHaveAccessibilityValue({ text: "Féminin" });
  expect(screen.queryByText("Volley professionnel")).toBeNull();
  expect(lastSearchParams("/teams")).toMatchObject({
    q: "Absent",
    gender: "female",
  });
});

it("clears a withdrawn format in the open selector and retains other draft edits", async () => {
  // Given
  const user = userEvent.setup();
  await renderSearch();
  await openFilters();
  await choose("Genre", "Mixte");
  await choose("Saison", oldSeason.label);
  await choose("Format", "4 × 4");
  await user.press(screen.getByRole("button", { name: "Format" }));
  await screen.findByRole("radio", { name: "4 × 4", checked: true });
  formats = ["6x6"];
  seasons = [futureSeason, season, oldSeason];

  // When
  await act(async () => {
    await client.refetchQueries({ queryKey: ["/sporting-search-options"] });
  });

  // Then
  expect(
    await screen.findByRole("radio", { name: "Tout afficher", checked: true }),
  ).toBeVisible();
  await user.press(screen.getByRole("button", { name: "Retour" }));
  expect(
    screen.getByRole("button", { name: "Genre" }),
  ).toHaveAccessibilityValue({ text: "Mixte" });
  expect(
    screen.getByRole("button", { name: "Saison" }),
  ).toHaveAccessibilityValue({ text: oldSeason.label });
  await applyFilters();
  await openFilters();
  expect(
    screen.getByRole("button", { name: "Genre" }),
  ).toHaveAccessibilityValue({ text: "Mixte" });
});

it("retains All when an empty catalogue after Retry later gains seasons", async () => {
  // Given
  choicesFail = true;
  const user = userEvent.setup();
  await renderSearch();
  await screen.findByRole("button", { name: "Réessayer" });
  expect(screen.queryByRole("button", { name: "Saison" })).toBeNull();
  choicesFail = false;
  seasons = [];

  // When
  await user.press(screen.getByRole("button", { name: "Réessayer" }));

  // Then
  await openFilters({ selected: false });
  expect(
    screen.getByRole("button", { name: "Saison" }),
  ).toHaveAccessibilityValue({ text: "Toutes les saisons" });
  await user.press(screen.getByRole("button", { name: "Fermer" }));

  // When seasons first become available, the initialized All choice still applies.
  seasons = [futureSeason, season];
  await act(() =>
    client.refetchQueries({ queryKey: ["/sporting-search-options"] }),
  );

  // Then
  await openFilters({ selected: true });
  expect(
    screen.getByRole("button", { name: "Saison" }),
  ).toHaveAccessibilityValue({ text: "Toutes les saisons" });
});

it("reads options again on a new visit after an initial failure without data", async () => {
  // Given: this visit has no successful catalogue to retain.
  choicesFail = true;
  const user = userEvent.setup();
  await renderSearch();
  await user.paste(screen.getByLabelText("Rechercher"), "Volley");
  await screen.findByRole("button", { name: "Réessayer" });
  await act(() => router.replace("/detail"));
  await screen.findByText("Controlled detail destination");
  choicesFail = false;
  seasons = [futureSeason, season, oldSeason];

  // When: a new visit reads current choices without pressing a retry or filter control.
  await act(() => router.push("/search"));
  await layoutNativeTabs();
  await user.paste(screen.getByLabelText("Rechercher"), "Volley");

  // Then
  await screen.findByText("Volley professionnel");
  expect(lastSearchParams("/teams")).toMatchObject({
    seasonId: futureSeason.id,
  });
});

it("cancels a superseded filter read and rejects its late completion", async () => {
  // Given: generated transport, Query and native routes remain real; only HTTP is delayed.
  const user = userEvent.setup();
  const response = Promise.withResolvers<Response>();
  let oldSignal: AbortSignal | undefined;
  mockFetch.mockImplementation((url: string, options?: RequestInit) => {
    const parsed = new URL(url);
    if (
      parsed.pathname.endsWith("/teams") &&
      !parsed.searchParams.has("gender")
    ) {
      oldSignal = options?.signal ?? undefined;
      return response.promise;
    }
    return publicReads(url);
  });
  await renderSearch();
  await user.paste(await screen.findByLabelText("Rechercher"), "Volley");
  await waitFor(() => expect(oldSignal).toBeDefined());

  // When
  await openFilters();
  await choose("Genre", "Féminin");
  await applyFilters();
  await screen.findByText("Volley professionnel");
  await act(async () =>
    response.resolve(
      Response.json({
        teams: [
          {
            team: { id: firstId, name: "Obsolete filter result" },
            season,
            classification: {},
            professional: true,
          },
        ],
      }),
    ),
  );

  // Then
  expect(oldSignal?.aborted).toBe(true);
  expect(screen.queryByText("Obsolete filter result")).toBeNull();
  expect(screen.getByText("Volley professionnel")).toBeOnTheScreen();
});

it("restores the current tab text and filters after an ordinary detail-route return", async () => {
  // Given: destination content is controlled; the actual Router retains the search visit underneath it.
  const user = userEvent.setup();
  await renderSearch();
  await user.press(screen.getByRole("tab", { name: "Poules" }));
  await user.paste(screen.getByLabelText("Rechercher"), "Volley");
  await openFilters();
  await choose("Genre", "Masculin");
  await applyFilters();
  await screen.findByRole("link", { name: "Poule A, 2026/2027" });

  // When
  await act(() => router.push("/detail"));
  await screen.findByText("Controlled detail destination");
  await act(() => router.back());

  // Then
  expect(
    screen.getByRole("tab", { name: "Poules", selected: true }),
  ).toBeOnTheScreen();
  expect(screen.getByDisplayValue("Volley")).toBeOnTheScreen();
  expect(
    screen.getByRole("link", { name: "Poule A, 2026/2027" }),
  ).toBeOnTheScreen();
  await openFilters();
  expect(
    screen.getByRole("button", { name: "Genre" }),
  ).toHaveAccessibilityValue({ text: "Masculin" });
});

it("reconciles disappeared draft choices on successful reload without erasing other edits", async () => {
  // Given
  await renderSearch();
  await openFilters();
  await choose("Saison", oldSeason.label);
  await choose("Division", division.name);
  await choose("Genre", "Mixte");
  seasons = [futureSeason, season];
  divisions = [];

  // When
  await act(async () =>
    client.refetchQueries({ queryKey: ["/sporting-search-options"] }),
  );

  // Then
  await waitFor(() =>
    expect(
      screen.getByRole("button", { name: "Saison" }),
    ).toHaveAccessibilityValue({ text: futureSeason.label }),
  );
  expect(
    screen.getByRole("button", { name: "Division" }),
  ).toHaveAccessibilityValue({ text: "Tout afficher" });
  expect(
    screen.getByRole("button", { name: "Genre" }),
  ).toHaveAccessibilityValue({ text: "Mixte" });
});

it("retains sporting filters when clearing the shared search field", async () => {
  // Given
  const user = userEvent.setup();
  await renderSearch();
  await openFilters();
  await choose("Saison", oldSeason.label);
  await choose("Genre", "Féminin");
  await applyFilters();
  await user.paste(screen.getByLabelText("Rechercher"), "Volley");
  await screen.findByRole("header", { name: "1 résultat chargé" });
  expect(screen.getByLabelText("Rechercher")).toHaveDisplayValue("Volley");

  // When
  await user.press(
    screen.getByRole("button", { name: "Effacer la recherche" }),
  );

  // Then
  expect(screen.getByLabelText("Rechercher")).toHaveDisplayValue("");
  expect(
    await screen.findByRole("header", { name: "Exemples" }),
  ).toBeOnTheScreen();
  await openFilters();
  expect(
    screen.getByRole("button", { name: "Saison" }),
  ).toHaveAccessibilityValue({ text: oldSeason.label });
  expect(
    screen.getByRole("button", { name: "Genre" }),
  ).toHaveAccessibilityValue({ text: "Féminin" });
});

it.each(["Saison", "Division", "Format", "Genre"])(
  "replaces failed %s choices with the shared card and keeps the draft through Retry",
  async (field) => {
    // Given: a real mounted RHF draft has an unapplied choice.
    const user = userEvent.setup();
    await renderSearch();
    await openFilters();
    await choose("Genre", "Féminin");
    await user.press(screen.getByRole("button", { name: field }));
    await screen.findAllByRole("radio");
    choicesFail = true;

    // When
    await act(async () =>
      client.refetchQueries({
        queryKey: ["/sporting-search-options"],
        type: "active",
      }),
    );

    // Then
    expect(await screen.findByRole("alert")).toBeOnTheScreen();
    expect(screen.queryAllByRole("radio")).toHaveLength(0);
    expect(screen.getByRole("button", { name: "Retour" })).toBeEnabled();
    const pending = Promise.withResolvers<Response>();
    mockFetch.mockImplementation((url: string) =>
      new URL(url).pathname.endsWith("/sporting-search-options")
        ? pending.promise
        : publicReads(url),
    );

    // When
    await user.press(screen.getByRole("button", { name: "Réessayer" }));

    // Then
    expect(
      screen.getByRole("button", { name: "Réessayer", busy: true }),
    ).toBeDisabled();
    expect(screen.queryAllByRole("radio")).toHaveLength(0);

    // When
    await act(async () =>
      pending.resolve(Response.json({ status: 503 }, { status: 503 })),
    );

    // Then
    expect(
      await screen.findByRole("button", { name: "Réessayer", busy: false }),
    ).toBeEnabled();

    // When
    choicesFail = false;
    mockFetch.mockImplementation(publicReads);
    await user.press(screen.getByRole("button", { name: "Réessayer" }));
    await screen.findByRole("radio", { checked: true });
    await user.press(screen.getByRole("button", { name: "Retour" }));

    // Then
    expect(
      screen.getByRole("button", { name: "Genre" }),
    ).toHaveAccessibilityValue({ text: "Féminin" });
  },
);

it("keeps invalid choice parameters closable without inventing a retry", async () => {
  // Given
  const user = userEvent.setup();
  await renderSearch();
  await openFilters();

  // When
  await act(async () => router.push("/search/choice?field=unknown"));

  // Then
  expect(await screen.findByRole("alert")).toBeOnTheScreen();
  expect(screen.queryByRole("button", { name: "Réessayer" })).toBeNull();
  expect(screen.queryAllByRole("radio")).toHaveLength(0);

  // When
  await user.press(screen.getByRole("button", { name: "Retour" }));

  // Then
  expect(
    screen.getByRole("button", { name: "Appliquer les filtres" }),
  ).toBeOnTheScreen();
});
