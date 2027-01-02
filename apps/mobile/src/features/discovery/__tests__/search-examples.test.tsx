import { AdvertisingProviders } from "@/features/advertising/test-support/advertising-providers";
import { useLayoutEffect, type PropsWithChildren } from "react";
import type { QueryClient } from "@tanstack/react-query";
import { layoutNativeTabs } from "@/shared/native/test-support/tab-view-native";
import { Text } from "react-native";
import { router } from "expo-router";
import { renderRouter } from "expo-router/testing-library";
import {
  act,
  cleanup,
  screen,
  userEvent,
  waitFor,
  within,
} from "@testing-library/react-native";
import { SearchJourneyLayout } from "../test-support/search-journey-layout";
import { SearchScreen } from "../screens/search-screen";
import ClubRoute from "@/app/(ordinary)/(tabs)/(discovery,following,home,profile)/clubs/[clubId]";
import { SearchFilters } from "../components/search-filters";
import { SearchFilterChoice } from "../components/search-filter-choice";
import {
  useAccountSession,
  type AccountSession,
} from "@/features/accounts/session/account-session-provider";
import {
  mockAuth0,
  credentialsFor,
} from "@/features/accounts/test-support/native-auth0";
import { initializeV2Installation } from "@/features/onboarding/initialize-v2-installation";
import { applicationAccessResponse } from "@/shared/api/test-support/application-access";
import {
  clubDetail,
  clubResults,
  firstId,
  poolResults,
  season,
  secondId,
  teamResults,
} from "../test-support/search-data";
import { SearchProviders } from "../test-support/search-providers";
import { createQueryClient } from "@/shared/query/query-client";
import { usePro, type ProContext } from "@/features/pro";
import { mockPurchases } from "@/features/pro/test-support/native-purchases";
import {
  customerInfo,
  entitlement,
} from "@/features/pro/test-support/customer-info";
import { prepareProNativeIO } from "@/features/pro/test-support/pro-harness";
import * as proSessionModule from "@/features/pro/pro-session";
import { accountResponse } from "@/features/accounts/test-support/account-response";

jest.mock("expo-constants", () => ({
  __esModule: true,
  default: {
    expoConfig: {
      extra: {
        revenueCat: { iosApiKey: "test_public", androidApiKey: "test_public" },
      },
    },
  },
}));
jest.mock("@/features/onboarding/initialize-v2-installation");
jest.mock("expo/fetch", () => ({
  fetch: (...args: unknown[]) => mockFetch(...args),
}));
const mockFetch = jest.fn();
const environment = { ...process.env };
let client: QueryClient;
let publicClient: QueryClient;
let session: AccountSession;
let pro: ProContext;

/** Controls HTTP only; the generated client, Query, navigation and feature owners stay real. */
async function publicReads(url: string): Promise<Response> {
  const parsed = new URL(url);
  if (parsed.pathname.endsWith("/application-access")) {
    return Response.json(applicationAccessResponse());
  }
  if (parsed.pathname.endsWith("/accounts/me")) {
    return Response.json(accountResponse({ accountId: firstId }));
  }
  if (parsed.pathname.endsWith("/sporting-search-options")) {
    return Response.json({
      resourceType: parsed.searchParams.get("resourceType"),
      seasons: [season],
      divisions: [],
      formats: ["6x6"],
      genders: ["female"],
    });
  }
  if (parsed.pathname.endsWith("/clubs")) {
    return Response.json(clubResults);
  }
  if (parsed.pathname.endsWith(`/clubs/${secondId}`)) {
    return Response.json(clubDetail);
  }
  if (parsed.pathname.endsWith("/teams")) {
    return Response.json(teamResults);
  }
  if (parsed.pathname.endsWith("/pools")) {
    return Response.json(poolResults);
  }
  throw new Error(`Unexpected controlled path ${parsed.pathname}`);
}

/** Observes the account and entitlement established by the real providers. */
function ObserveEligibility({ children }: Readonly<PropsWithChildren>) {
  const account = useAccountSession();
  const current = usePro();
  useLayoutEffect(() => {
    session = account;
    pro = current;
  }, [account, current]);
  return children;
}

beforeEach(() => {
  jest.replaceProperty(
    proSessionModule,
    "proSession",
    proSessionModule.createProSession(),
  );
  prepareProNativeIO();
  publicClient = createQueryClient();
  process.env.EXPO_PUBLIC_API_URL = "https://api.example.invalid";
  process.env.EXPO_PUBLIC_AUTH0_DOMAIN = "identity.example.invalid";
  process.env.EXPO_PUBLIC_AUTH0_CLIENT_ID = "test-client";
  jest.mocked(initializeV2Installation).mockResolvedValue(undefined);
  mockAuth0.hasValidCredentials.mockReset().mockResolvedValue(false);
  mockAuth0.getCredentials
    .mockReset()
    .mockResolvedValue(credentialsFor("synthetic-user"));
  mockFetch.mockReset().mockImplementation(publicReads);
});
afterEach(async () => {
  await cleanup();
  client?.clear();
  publicClient.clear();
  process.env = { ...environment };
  jest.restoreAllMocks();
});

/** Keeps the actual visit across native filter/detail routes; layout and transport alone are controlled. */
async function renderSearch() {
  await renderRouter(
    {
      _layout: SearchJourneyLayout,
      search: SearchScreen,
      "search/(sheets)/filters": SearchFilters,
      "search/(sheets)/choice": SearchFilterChoice,
      "clubs/[clubId]": ClubRoute,
      home: () => <Text>Accueil de test</Text>,
    },
    {
      initialUrl: "/search",
      wrapper: ({ children }) => (
        <SearchProviders
          publicClient={publicClient}
          onClient={(current) => {
            client = current;
          }}
        >
          <AdvertisingProviders>
            <ObserveEligibility>{children}</ObserveEligibility>
          </AdvertisingProviders>
        </SearchProviders>
      ),
    },
  );
  await layoutNativeTabs();
}

/** Counts collection requests without conflating options, media or admission reads. */
function collectionCalls(collection: string) {
  return mockFetch.mock.calls.filter(([url]) =>
    new URL(url).pathname.endsWith("/" + collection),
  );
}

it("retains the Exemples heading while initial sporting choices and example rows load", async () => {
  // Given: real visit and Query owners wait independently on the two HTTP responses.
  const options = Promise.withResolvers<Response>();
  const examples = Promise.withResolvers<Response>();
  mockFetch.mockImplementation((url: string) => {
    const parsed = new URL(url);
    if (
      parsed.pathname.endsWith("/sporting-search-options") &&
      parsed.searchParams.get("resourceType") === "team"
    ) {
      return options.promise;
    }
    return parsed.pathname.endsWith("/teams")
      ? examples.promise
      : publicReads(url);
  });

  // When
  await renderSearch();

  // Then
  expect(screen.getByRole("header", { name: "Exemples" })).toBeOnTheScreen();
  expect(
    screen.getByRole("progressbar", { name: "Chargement des résultats" }),
  ).toBeOnTheScreen();
  expect(collectionCalls("teams")).toHaveLength(0);

  // When
  await act(async () =>
    options.resolve(
      await publicReads(
        "https://api.example.invalid/sporting-search-options?resourceType=team",
      ),
    ),
  );
  await waitFor(() => expect(collectionCalls("teams")).toHaveLength(1));

  // Then
  expect(screen.getByRole("header", { name: "Exemples" })).toBeOnTheScreen();
  expect(
    screen.getByRole("progressbar", { name: "Chargement des résultats" }),
  ).toBeOnTheScreen();

  // When
  await act(async () =>
    examples.resolve(await publicReads("https://api.example.invalid/teams")),
  );

  // Then
  expect(await screen.findByText("Volley des Rives")).toBeOnTheScreen();
  expect(
    within(screen.getByLabelText("Exemples")).getByRole("header", {
      name: "Exemples",
    }),
  ).toBeOnTheScreen();
  expect(screen.queryByRole("progressbar")).not.toBeOnTheScreen();
});

it.each([
  ["guest", "guest"],
  ["free", "inactive"],
  ["Pro", "active"],
  ["unknown", "unavailable"],
])("opens examples in every public tab for %s", async (access, expectedPro) => {
  // Given: real account/Pro owners consume only controlled HTTP and native SDK evidence.
  mockAuth0.hasValidCredentials.mockResolvedValue(access !== "guest");
  const info = customerInfo({
    active: access === "Pro" ? { "Blockout Pro": entitlement() } : {},
    all: {},
    verification: mockPurchases.VERIFICATION_RESULT.NOT_REQUESTED,
  });
  mockPurchases.logIn.mockResolvedValue({
    customerInfo: info,
    created: false,
  });
  if (access === "unknown") {
    mockPurchases.getCustomerInfo.mockRejectedValue(
      new Error("Synthetic store outage"),
    );
  } else {
    mockPurchases.getCustomerInfo.mockResolvedValue(info);
  }
  const user = userEvent.setup();
  await renderSearch();
  await screen.findByText("Volley des Rives");
  await waitFor(() =>
    expect(session.status).toBe(access === "guest" ? "guest" : "authenticated"),
  );
  await waitFor(() =>
    expect(session.accountId).toBe(access === "guest" ? null : firstId),
  );
  await waitFor(() => expect(pro.state.status).toBe(expectedPro));
  if (access === "unknown") {
    await waitFor(() =>
      expect(pro.state).toEqual({
        status: "unavailable",
        reason: "customer-info",
        operation: "idle",
      }),
    );
  }

  // When
  await user.press(screen.getByRole("tab", { name: "Clubs" }));
  await screen.findByText("Niort");
  await user.press(screen.getByRole("tab", { name: "Poules" }));
  await screen.findByText("Poule A");

  // Then
  expect(screen.getByRole("header", { name: "Exemples" })).toBeOnTheScreen();
  expect(screen.getByLabelText("Exemples")).toBeOnTheScreen();
  expect(
    screen.queryByText(/résultats chargés|total|Fin des résultats/),
  ).not.toBeOnTheScreen();
  expect(
    collectionCalls("teams")
      .concat(collectionCalls("clubs"), collectionCalls("pools"))
      .every(
        ([, options]) => !new Headers(options.headers).has("Authorization"),
      ),
  ).toBe(true);
  expect(pro.state.status).toBe(expectedPro);
});

it("preserves the example context through detail, tabs, whitespace and clearing text", async () => {
  // Given
  const user = userEvent.setup();
  await renderSearch();
  await user.press(screen.getByRole("tab", { name: "Clubs" }));
  await screen.findByText("Niort");

  // When
  await act(async () => router.push(`/clubs/${secondId}`));
  await screen.findByText("Volley Niort");
  await act(async () => router.back());
  await user.press(screen.getByRole("tab", { name: "Poules" }));
  await screen.findByText("Poule A");
  await user.press(screen.getByRole("tab", { name: "Clubs" }));
  await user.paste(screen.getByLabelText("Rechercher"), "  \t\u2003");
  await user.clear(screen.getByLabelText("Rechercher"));
  await user.paste(screen.getByLabelText("Rechercher"), "Volley");
  const results = await screen.findByLabelText("Résultats de recherche");
  expect(
    within(results).getByRole("header", { name: "2 résultats chargés" }),
  ).toBeOnTheScreen();
  await user.press(
    screen.getByRole("button", { name: "Effacer la recherche" }),
  );

  // Then
  expect(
    await screen.findByRole("header", { name: "Exemples" }),
  ).toBeOnTheScreen();
  expect(screen.getAllByText("Volley")).toHaveLength(2);

  // When: an existing owner requests a reread.
  await act(async () =>
    client.refetchQueries({ queryKey: ["discovery-examples"], type: "active" }),
  );

  // Then
  const reread = new URL(collectionCalls("clubs").at(-1)![0]);
  expect([...reread.searchParams.keys()]).toEqual([]);
});

it.each(["tab", "text"])(
  "reuses cached examples then accepts a changed current read after returning from %s",
  async (away) => {
    // Given: the same context has cached examples while another context is visible.
    const user = userEvent.setup();
    await renderSearch();
    await user.press(screen.getByRole("tab", { name: "Clubs" }));
    await screen.findByText("Niort");
    if (away === "tab") {
      await user.press(screen.getByRole("tab", { name: "Poules" }));
      await screen.findByText("Poule A");
    } else {
      await user.paste(screen.getByLabelText("Rechercher"), "Volley");
      await screen.findByRole("header", { name: "2 résultats chargés" });
    }
    const current = Promise.withResolvers<Response>();
    let read: URL | undefined;
    mockFetch.mockImplementation((url: string) => {
      const parsed = new URL(url);
      if (parsed.pathname.endsWith("/clubs")) {
        read = parsed;
        return current.promise;
      }
      return publicReads(url);
    });

    // When: ordinary subscription resumes the same empty-text context.
    if (away === "tab") {
      await user.press(screen.getByRole("tab", { name: "Clubs" }));
    } else {
      await user.press(
        screen.getByRole("button", { name: "Effacer la recherche" }),
      );
    }

    // Then: useful cached rows remain visible while the current read is pending.
    expect(await screen.findByText("Niort")).toBeOnTheScreen();
    await waitFor(() => expect(read).toBeDefined());
    expect(read?.search).toBe("");
    expect(screen.getByRole("header", { name: "Exemples" })).toBeOnTheScreen();

    // When: current data selects a different public identity.
    await act(async () =>
      current.resolve(
        Response.json({
          clubs: [
            {
              club: {
                id: "cccccccc-0000-4000-8000-000000000003",
                name: "Nouvel exemple",
              },
              city: "Rennes",
            },
          ],
        }),
      ),
    );

    // Then: successful current examples replace the previous selection without a refresh control.
    expect(await screen.findByText("Rennes")).toBeOnTheScreen();
    expect(screen.queryByText("Niort")).not.toBeOnTheScreen();
    expect(
      screen.queryByRole("button", { name: /Actualiser|Rafraîchir/ }),
    ).not.toBeOnTheScreen();
  },
);

it("masks cached examples on failure and repopulates a formerly empty current selection", async () => {
  // Given: a failed reread follows successful usable examples.
  const user = userEvent.setup();
  await renderSearch();
  await user.press(screen.getByRole("tab", { name: "Clubs" }));
  await screen.findByText("Niort");
  mockFetch.mockImplementation((url: string) =>
    new URL(url).pathname.endsWith("/clubs")
      ? Promise.reject(new TypeError("offline"))
      : publicReads(url),
  );

  // When
  await act(async () =>
    client.refetchQueries({ queryKey: ["discovery-examples"], type: "active" }),
  );

  // Then
  expect(
    await screen.findByRole("button", { name: "Réessayer" }),
  ).toBeOnTheScreen();
  expect(screen.queryByText("Niort")).not.toBeOnTheScreen();
  expect(
    screen.queryByText("Pas d’exemple pour l’instant"),
  ).not.toBeOnTheScreen();
  mockFetch.mockImplementation((url: string) =>
    new URL(url).pathname.endsWith("/clubs")
      ? Promise.resolve(Response.json({ clubs: [] }))
      : publicReads(url),
  );

  // When: retry establishes an actual successful empty selection.
  await user.press(screen.getByRole("button", { name: "Réessayer" }));

  // Then
  await screen.findByText("Pas d’exemple pour l’instant");
  expect(screen.queryByText("Niort")).not.toBeOnTheScreen();
  mockFetch.mockImplementation(publicReads);

  // When: an ordinary later read sees newly eligible examples.
  await act(async () =>
    client.refetchQueries({ queryKey: ["discovery-examples"], type: "active" }),
  );

  // Then: an earlier empty response does not permanently exhaust discovery.
  expect(await screen.findByText("Niort")).toBeOnTheScreen();
  expect(
    screen.queryByText("Pas d’exemple pour l’instant"),
  ).not.toBeOnTheScreen();
});

it("reloads examples for changed filters within the default season", async () => {
  // Given
  const user = userEvent.setup();
  await renderSearch();
  await screen.findByText("Volley des Rives");
  expect(collectionCalls("teams").map(([url]) => url)).toEqual([
    expect.stringContaining("seasonId=" + season.id),
  ]);

  // When
  await user.press(screen.getByRole("button", { name: "Filtres" }));
  await user.press(await screen.findByRole("button", { name: "Genre" }));
  await user.press(await screen.findByRole("radio", { name: "Féminin" }));
  await user.press(
    await screen.findByRole("button", { name: "Appliquer les filtres" }),
  );

  // Then
  expect(
    await screen.findByRole("link", {
      name: "Volley des Rives, Féminin, 6 × 6, 2026/2027",
    }),
  ).toBeOnTheScreen();
  expect(screen.queryByText("Club public")).toBeNull();
  const filtered = new URL(collectionCalls("teams").at(-1)![0]);
  expect(filtered.searchParams.get("gender")).toBe("female");
  expect(filtered.searchParams.get("seasonId")).toBe(season.id);
  expect([...filtered.searchParams.keys()].sort()).toEqual([
    "gender",
    "seasonId",
  ]);
});

it("explains empty filtered examples and clears their existing criteria", async () => {
  // Given
  mockFetch.mockImplementation((url: string) => {
    const parsed = new URL(url);
    return parsed.pathname.endsWith("/teams") &&
      parsed.searchParams.get("gender") === "female"
      ? Promise.resolve(Response.json({ teams: [] }))
      : publicReads(url);
  });
  const user = userEvent.setup();
  await renderSearch();
  await screen.findByText("Volley des Rives");
  await user.press(screen.getByRole("button", { name: "Filtres" }));
  await user.press(await screen.findByRole("button", { name: "Genre" }));
  await user.press(await screen.findByRole("radio", { name: "Féminin" }));
  await user.press(
    await screen.findByRole("button", { name: "Appliquer les filtres" }),
  );
  await screen.findByText("Pas d’exemple pour l’instant");
  expect(
    screen.getByText("Effacez les critères pour élargir la recherche."),
  ).toBeOnTheScreen();

  // When
  await user.press(
    screen.getByRole("button", { name: "Effacer les critères" }),
  );

  // Then
  expect(await screen.findByText("Volley des Rives")).toBeOnTheScreen();
  expect(
    screen.getByRole("tab", { name: "Équipes", selected: true }),
  ).toBeOnTheScreen();
  const reads = collectionCalls("teams");
  expect(new URL(reads[reads.length - 1][0]).searchParams.has("gender")).toBe(
    false,
  );
});

it("retains benign example rows after a detail refusal until their own refresh", async () => {
  // Given
  const user = userEvent.setup();
  await renderSearch();
  await user.press(screen.getByRole("tab", { name: "Clubs" }));
  await screen.findByText("Niort");
  mockFetch.mockImplementation((url: string) =>
    new URL(url).pathname.endsWith(`/clubs/${secondId}`)
      ? Promise.resolve(Response.json({}, { status: 404 }))
      : publicReads(url),
  );

  // When
  await act(async () => router.push(`/clubs/${secondId}`));
  await screen.findByRole("alert");
  await act(async () => router.back());

  // Then
  expect(await screen.findByText("Niort")).toBeOnTheScreen();

  // When
  mockFetch.mockImplementation((url: string) =>
    new URL(url).pathname.endsWith("/clubs")
      ? Promise.resolve(Response.json({ clubs: [] }))
      : publicReads(url),
  );
  await act(async () =>
    client.refetchQueries({ queryKey: ["discovery-examples"], type: "active" }),
  );

  // Then
  await screen.findByText("Pas d’exemple pour l’instant");
  expect(screen.queryByText("Niort")).not.toBeOnTheScreen();
});

it("keeps an initial example failure retryable instead of presenting an empty catalogue", async () => {
  // Given
  mockFetch.mockImplementation((url: string) =>
    new URL(url).pathname.endsWith("/teams")
      ? Promise.reject(new TypeError("offline"))
      : publicReads(url),
  );
  const user = userEvent.setup();
  await renderSearch();

  // When
  await screen.findByRole("alert");

  // Then
  expect(screen.queryByText(/Aucun résultat/)).not.toBeOnTheScreen();
  expect(screen.queryByRole("header", { name: "Exemples" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Filtres" })).toBeNull();
  expect(screen.getByPlaceholderText("Rechercher")).toBeEnabled();
  expect(collectionCalls("teams")).toHaveLength(1);
  mockFetch.mockImplementation(publicReads);

  // When
  await user.press(screen.getByRole("button", { name: "Réessayer" }));

  // Then
  expect(await screen.findByText("Volley des Rives")).toBeOnTheScreen();
  expect(
    screen.getByRole("button", { name: "Filtres", selected: false }),
  ).toBeEnabled();
  expect(collectionCalls("teams")).toHaveLength(2);
});

it("keeps an explicitly reselected default season in the same example mode", async () => {
  // Given
  const user = userEvent.setup();
  await renderSearch();
  await screen.findByText("Volley des Rives");
  const reads = collectionCalls("teams").length;

  // When
  await user.press(screen.getByRole("button", { name: "Filtres" }));
  await user.press(await screen.findByRole("button", { name: "Saison" }));
  await user.press(await screen.findByRole("radio", { name: "2026/2027" }));
  await user.press(
    await screen.findByRole("button", { name: "Appliquer les filtres" }),
  );

  // Then
  expect(await screen.findByText("Volley des Rives")).toBeOnTheScreen();
  expect(screen.getByRole("header", { name: "Exemples" })).toBeOnTheScreen();
  expect(collectionCalls("teams")).toHaveLength(reads);
});

it("reuses the same admitted context cache across a new Search visit while reading current examples", async () => {
  // Given: Search leaves its admitted Query owner alive when another main route is shown.
  const user = userEvent.setup();
  await renderSearch();
  await user.press(screen.getByRole("tab", { name: "Clubs" }));
  await screen.findByText("Niort");
  await act(async () => router.replace("/home"));
  await screen.findByText("Accueil de test");
  const current = Promise.withResolvers<Response>();
  let read: URL | undefined;
  mockFetch.mockImplementation((url: string) => {
    const parsed = new URL(url);
    if (parsed.pathname.endsWith("/clubs")) {
      read = parsed;
      return current.promise;
    }
    return publicReads(url);
  });

  // When: a new visit returns before ordinary cache collection.
  await act(async () => router.replace("/search"));
  await layoutNativeTabs();
  await user.press(screen.getByRole("tab", { name: "Clubs" }));

  // Then: the same cache remains useful during the normal current read.
  expect(await screen.findByText("Niort")).toBeOnTheScreen();
  await waitFor(() => expect(read).toBeDefined());
  expect(read?.search).toBe("");

  // When: the current read establishes absence.
  await act(async () => current.resolve(Response.json({ clubs: [] })));

  // Then
  expect(
    await screen.findByText("Pas d’exemple pour l’instant"),
  ).toBeOnTheScreen();
  expect(screen.queryByText("Niort")).not.toBeOnTheScreen();
});

it("keeps an inactive example read separate from the visible context", async () => {
  // Given: a mounted observer retains its pending read while another tab is visible.
  const pending = Promise.withResolvers<Response>();
  let signal: AbortSignal | undefined;
  mockFetch.mockImplementation((url: string, options: RequestInit) => {
    if (new URL(url).pathname.endsWith("/clubs")) {
      signal = options.signal ?? undefined;
      return pending.promise;
    }
    return publicReads(url);
  });
  const user = userEvent.setup();
  await renderSearch();
  await user.press(screen.getByRole("tab", { name: "Clubs" }));
  await waitFor(() => expect(signal).toBeDefined());

  // When
  await user.press(screen.getByRole("tab", { name: "Poules" }));
  await screen.findByText("Poule A");
  await act(async () =>
    pending.resolve(
      Response.json({
        clubs: [
          {
            club: { id: secondId, name: "Ancien exemple" },
          },
        ],
      }),
    ),
  );

  // Then
  expect(signal?.aborted).toBe(false);
  expect(screen.queryByText("Ancien exemple")).not.toBeOnTheScreen();
  expect(screen.getByRole("header", { name: "Exemples" })).toBeOnTheScreen();
});

it("allows a new visit to select an identity whose previous detail refusal is still cached", async () => {
  // Given: the old visit retains its accepted Niort row after the F03 detail returns 404.
  const user = userEvent.setup();
  await renderSearch();
  await user.press(screen.getByRole("tab", { name: "Clubs" }));
  await screen.findByText("Niort");
  mockFetch.mockImplementation((url: string) =>
    new URL(url).pathname.endsWith(`/clubs/${secondId}`)
      ? Promise.resolve(Response.json({ status: 404 }, { status: 404 }))
      : publicReads(url),
  );
  await act(async () => router.push(`/clubs/${secondId}`));
  await screen.findByRole("alert");
  await act(async () => router.back());
  expect(screen.getByText("Niort")).toBeOnTheScreen();
  await act(async () => router.replace("/home"));
  await screen.findByText("Accueil de test");
  mockFetch.mockImplementation(publicReads);

  // When: new current backend authority admits the identity in a new visit.
  await act(async () => router.replace("/search"));
  await layoutNativeTabs();
  await user.press(screen.getByRole("tab", { name: "Clubs" }));

  // Then
  expect(await screen.findByText("Niort")).toBeOnTheScreen();
  expect(new URL(collectionCalls("clubs").at(-1)![0]).search).toBe("");

  // When: a reopened detail read is abandoned before it can establish new authority.
  const pending = Promise.withResolvers<Response>();
  let signal: AbortSignal | undefined;
  mockFetch.mockImplementation((url: string, options: RequestInit) => {
    if (new URL(url).pathname.endsWith(`/clubs/${secondId}`)) {
      signal = options.signal ?? undefined;
      return pending.promise;
    }
    return publicReads(url);
  });
  await act(async () => router.push(`/clubs/${secondId}`));
  await waitFor(() => expect(signal).toBeDefined());
  await act(async () => router.back());
  await act(async () =>
    pending.resolve(
      await publicReads(`https://api.example.invalid/clubs/${secondId}`),
    ),
  );

  // Then: native cancellation restores the historical error, which must not remove current examples.
  expect(signal?.aborted).toBe(true);
  expect(screen.getByText("Niort")).toBeOnTheScreen();
});
