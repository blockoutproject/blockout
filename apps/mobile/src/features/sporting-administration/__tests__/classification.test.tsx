import { useLayoutEffect } from "react";
import { nativeAlertAction } from "@/shared/native/test-support/native-alert";
import { AccountFeedbackProvider } from "@/features/accounts/test-support/account-feedback-provider";
import { accountResponse } from "@/features/accounts/test-support/account-response";
import type {
  AccountPermissionsResponse,
  AcquisitionClassificationResponse,
  ClassificationDetailResponse,
  DivisionResponse,
} from "../../../../.generated/schemas/index.zod";
import {
  QueryClientProvider,
  useQueryClient,
  type QueryClient,
} from "@tanstack/react-query";
import {
  getGetDivisionLogoQueryKey,
  getGetPoolClassificationQueryKey,
  getGetMappingPackQueryKey,
  getListMappingPacksQueryKey,
  getListClubTeamsQueryKey,
} from "../../../../.generated/mobile";
import {
  cleanup,
  act,
  fireEvent,
  screen,
  userEvent,
  waitFor,
} from "@testing-library/react-native";
import { AccessibilityInfo, Alert, Pressable, Text } from "react-native";
import { Stack, router } from "expo-router";
import { renderRouter } from "expo-router/testing-library";
import { NavigationLink } from "@/shared/components/navigation-link";
import { sheetScreenOptions } from "@/shared/components/sheet";
import type { ComponentType, PropsWithChildren } from "react";
import RootLayout from "@/app/_layout";
import OnboardingRoute from "@/app/onboarding";
import OperationsLayout from "@/app/(operations)/_layout";
import RecoveryLayout from "@/app/(recovery)/_layout";
import ClassificationRoute from "@/app/(operations)/administration/classification/[kind]/[id]";
import DivisionsRoute from "@/app/(operations)/administration/divisions/index";
import DivisionFiltersRoute from "@/app/(operations)/administration/divisions/filters";
import DivisionRoute from "@/app/(operations)/administration/divisions/[id]";
import { PresentationScreen } from "../screens/presentation-screen";
import CreateDivisionRoute from "@/app/(operations)/administration/divisions/new";
import { AdministrationScreen } from "@/features/access/screens/administration-screen";
import { useCurrentAccount } from "@/features/accounts/current-account";
import { completeDiscovery } from "@/features/onboarding/discovery-state";
import { initializeV2Installation } from "@/features/onboarding/initialize-v2-installation";
import { createQueryClient } from "@/shared/query/query-client";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { applicationAccessResponse as mockAccess } from "@/shared/api/test-support/application-access";
import { AccessAdmissionProvider } from "@/features/access/queries/use-access-admission";
import { ApplicationAccessProvider } from "@/features/access/queries/use-application-access";
import { AccountSessionProvider } from "@/features/accounts/session/account-session-provider";
import {
  credentialsFor,
  mockAuth0,
} from "@/features/accounts/test-support/native-auth0";
import { ClassificationScreen } from "../screens/classification-screen";
import { DivisionsScreen } from "../screens/divisions-screen";
import { MappingScreen } from "../screens/mapping-screen";

jest.mock("@sentry/react-native", () => ({
  init: jest.fn(),
  captureException: jest.fn(),
  wrap: (component: ComponentType) => component,
}));
jest.mock("react-native-purchases", () => ({
  __esModule: true,
  default: jest.requireActual("@/features/pro/test-support/native-purchases")
    .mockPurchases,
}));
jest.mock("@/features/onboarding/initialize-v2-installation", () => ({
  initializeV2Installation: jest.fn(),
}));
jest.mock(
  "react-native-safe-area-context",
  () => jest.requireActual("react-native-safe-area-context/jest/mock").default,
);
jest.mock("react-native-keyboard-controller", () =>
  jest.requireActual("react-native-keyboard-controller/jest"),
);
jest.mock("react-native-auth0", () => {
  jest.requireActual("react-native").NativeModules.A0Auth0 = jest.requireActual(
    "@/features/accounts/test-support/native-auth0",
  ).mockAuth0;
  return jest.requireActual("react-native-auth0");
});
jest.mock("expo/fetch", () => ({
  fetch: (url: RequestInfo | URL, options?: RequestInit) =>
    String(url).endsWith("/application-access")
      ? Promise.resolve(Response.json(mockAccess()))
      : mockFetch(url, options),
}));
jest.mock("@react-native-async-storage/async-storage", () =>
  jest.requireActual(
    "@react-native-async-storage/async-storage/jest/async-storage-mock",
  ),
);
const mockFetch = jest.fn<
  Promise<Response>,
  [RequestInfo | URL, RequestInit?]
>();
const id = "00000000-0000-4000-8000-000000000178";
const divisionId = "00000000-0000-4000-8000-000000000179";
const inactiveId = "00000000-0000-4000-8000-000000000180";
const division: DivisionResponse = {
  id: divisionId,

  name: "National 2",
  color: "#123456",
  gradient: null,
  logo: { effectiveUrl: null, automaticUrl: null, manualUrl: null },
  active: true,
};
const classification: NonNullable<AcquisitionClassificationResponse> = {
  divisionId,
  format: "6x6",
  gender: "female",
};
let stored: ClassificationDetailResponse = {
  id,

  setting: null,
  effective: classification,
};
let permissions: AccountPermissionsResponse;
let client: QueryClient;
let publicClient = createQueryClient();
const environment = { ...process.env };

/** Deterministic transport responses still pass through the real generated schema boundary. */
function json(value: unknown, status = 200) {
  return new Response(JSON.stringify(value), {
    status,
    headers: {
      "Content-Type":
        status >= 400 ? "application/problem+json" : "application/json",
    },
  });
}

/** Synthetic baseline HTTP peer; each scenario owns its changed network outcome. */
async function respond(
  url: RequestInfo | URL,
  _options?: RequestInit,
): Promise<Response> {
  /** Routes controlled account, division catalogue and addressed classification reads. */
  function classificationResponse() {
    if (String(url).endsWith("/accounts/me")) {
      return accountResponse({
        accountId: "00000000-0000-4000-8000-000000000001",
        username: "Operator",
        email: "operator@example.invalid",
        permissions,
      });
    }
    if (String(url).includes("/divisions?")) {
      return {
        items: [
          division,
          { ...division, id: inactiveId, name: "Inactive", active: false },
        ],
      };
    }
    if (String(url).includes(`/divisions/${divisionId}`)) {
      return division;
    }
    if (String(url).includes("/packs/filter-options?")) {
      return {
        items: [{ id: inactiveId, label: "2026/2027" }],
        page: 0,
        hasNext: false,
      };
    }
    return stored;
  }

  return json(classificationResponse());
}

beforeEach(async () => {
  await completeDiscovery();
  jest.mocked(initializeV2Installation).mockResolvedValue();
  publicClient = createQueryClient();
  stored = { id, setting: null, effective: classification };
  permissions = {
    manageSportingClassification: true,
    manageDivisionLifecycle: true,
  };
  Object.assign(process.env, {
    EXPO_PUBLIC_API_URL: "https://api.example.invalid",
    EXPO_PUBLIC_AUTH0_DOMAIN: "identity.example.invalid",
    EXPO_PUBLIC_AUTH0_CLIENT_ID: "mobile-test",
  });
  mockAuth0.hasValidCredentials.mockReset().mockResolvedValue(true);
  mockAuth0.getCredentials
    .mockReset()
    .mockResolvedValue(credentialsFor("auth0|operator-178"));
  mockFetch.mockReset().mockImplementation(respond);
});
afterEach(async () => {
  await cleanup();
  client?.clear();
  publicClient.clear();
  process.env = { ...environment };
  jest.restoreAllMocks();
});

/** Selects the real private client with one-shot reads and no detached mutation GC timers in these scenarios. */
function PrivateQueries({ children }: Readonly<PropsWithChildren>) {
  const current = useQueryClient();
  useLayoutEffect(() => {
    client = current;
    current.setQueryDefaults([], { retry: false });
    current.setMutationDefaults([], { gcTime: Infinity });
  }, [current]);
  return children;
}

/** Uses real session, access, Query and theme owners; only device credentials and HTTP are controlled. */
async function renderEditor(
  kind: "pack" | "pool" | "divisions" | "division" | "mapping" = "pool",
) {
  await renderRouter(
    {
      _layout: () => (
        <Stack screenOptions={{ headerShown: false }}>
          <Stack.Screen name="editor" options={sheetScreenOptions} />
          <Stack.Screen
            name="administration/divisions/filters"
            options={sheetScreenOptions}
          />
        </Stack>
      ),
      index: () => {
        if (kind === "mapping") {
          return (
            <AccessAdmissionProvider>
              <MappingScreen />
            </AccessAdmissionProvider>
          );
        }
        if (kind === "division") {
          return <PresentationScreen target={{ kind, id: divisionId }} />;
        }
        return <Text>Mapping des poules</Text>;
      },
      "administration/divisions/index": DivisionsScreen,
      "administration/divisions/filters": DivisionFiltersRoute,
      editor: () => (
        <ClassificationScreen
          target={{ kind: kind === "pack" ? "pack" : "pool", id }}
        />
      ),
    },
    {
      initialUrl: kind === "divisions" ? "/administration/divisions" : "/",
      wrapper: ({ children }) => (
        <QueryClientProvider client={publicClient}>
          <ThemeProvider>
            <ApplicationAccessProvider>
              <AccountSessionProvider>
                <PrivateQueries>
                  <AccountFeedbackProvider>{children}</AccountFeedbackProvider>
                </PrivateQueries>
              </AccountSessionProvider>
            </ApplicationAccessProvider>
          </ThemeProvider>
        </QueryClientProvider>
      ),
    },
  );
  if (kind === "pack" || kind === "pool") {
    await act(() => router.push("/editor"));
  }
}

it("keeps Mapping criteria available during a pack read failure until the current read is refused", async () => {
  // Given: the default season is available independently of the packs that the criteria select.
  let failure: 403 | 503 = 503;
  mockFetch.mockImplementation((url, options) => {
    const { pathname } = new URL(String(url));
    return pathname.endsWith("/packs")
      ? Promise.resolve(
          json({ status: failure, title: "Unavailable" }, failure),
        )
      : respond(url, options);
  });
  const user = userEvent.setup();
  await renderEditor("mapping");
  const retry = await screen.findByRole("button", { name: "Réessayer" });
  expect(screen.getByRole("button", { name: "Filtres" })).toBeEnabled();
  expect(
    screen.getByLabelText("Rechercher un pack, une poule ou une source"),
  ).toBeOnTheScreen();

  // When: the same retry now refuses access to the pack list.
  failure = 403;
  await user.press(retry);

  // Then
  await waitFor(() =>
    expect(screen.queryByRole("button", { name: "Filtres" })).toBeNull(),
  );
  expect(
    screen.queryByLabelText("Rechercher un pack, une poule ou une source"),
  ).toBeNull();
  expect(screen.getByRole("button", { name: "Réessayer" })).toBeOnTheScreen();
});

it("clears Mapping filters and an unsent draft in place, restoring the latest season", async () => {
  // Given
  const reads: URLSearchParams[] = [];
  mockFetch.mockImplementation((url, options) => {
    const { pathname, searchParams } = new URL(String(url));
    if (pathname.endsWith("/packs")) {
      reads.push(searchParams);
      return Promise.resolve(json({ items: [], page: 0, hasNext: false }));
    }
    return respond(url, options);
  });
  const user = userEvent.setup();
  await renderEditor("mapping");
  await screen.findByText("Pas de pack à afficher");
  expect(screen.getByRole("button", { name: "Actualiser" })).toBeEnabled();
  const search = screen.getByLabelText(
    "Rechercher un pack, une poule ou une source",
  );
  await user.type(search, "poule", { submitEditing: true });
  await screen.findByText("Aucun pack pour ces critères");
  expect(reads.at(-1)?.get("search")).toBe("poule");
  await act(() =>
    router.setParams({
      status: "some",
      sourceId: divisionId,
      sourceLabel: "Source",
      seasonId: "all",
      seasonLabel: "Toutes les saisons",
    }),
  );
  await user.press(
    await screen.findByRole("button", { name: "Effacer la recherche" }),
  );
  await waitFor(() => expect(reads.at(-1)?.has("search")).toBe(false));
  await screen.findByText("Aucun pack pour ces critères");
  expect(screen.getByRole("button", { name: "Filtres actifs" })).toBeEnabled();
  await user.type(search, "brouillon");
  expect(search).toHaveDisplayValue("brouillon");
  expect(reads.at(-1)?.has("search")).toBe(false);
  expect(screen.queryByRole("button", { name: "Actualiser" })).toBeNull();
  expect(reads.at(-1)?.get("seasonId")).toBeNull();
  expect(reads.at(-1)?.get("status")).toBe("some");
  expect(reads.at(-1)?.get("sourceId")).toBe(divisionId);

  // When
  await user.press(
    screen.getByRole("button", { name: "Effacer les critères" }),
  );

  // Then
  await screen.findByText("Pas de pack à afficher");
  expect(search).toHaveDisplayValue("");
  expect(screen.getByRole("button", { name: "Filtres" })).toBeEnabled();
  expect(reads.at(-1)?.get("seasonId")).toBe(inactiveId);
  for (const key of ["search", "status", "sourceId"]) {
    expect(reads.at(-1)?.has(key)).toBe(false);
  }
  expect(router.canGoBack()).toBe(false);
});

it("announces the pending division catalogue without inventing editable rows", async () => {
  // Given
  const response = Promise.withResolvers<Response>();
  mockFetch.mockImplementation((url, options) =>
    String(url).includes("/divisions?")
      ? response.promise
      : respond(url, options),
  );

  // When
  await renderEditor("divisions");

  // Then
  expect(
    await screen.findByRole("progressbar", {
      name: "Chargement des divisions",
      busy: true,
    }),
  ).toBeOnTheScreen();
  expect(screen.getAllByRole("progressbar")).toHaveLength(1);
  expect(
    screen.queryByRole("link", { name: division.name }),
  ).not.toBeOnTheScreen();

  // When
  await act(() => response.resolve(Response.json({ items: [division] })));

  // Then
  expect(
    await screen.findByRole("link", { name: division.name }),
  ).toBeOnTheScreen();
  expect(screen.queryByRole("progressbar")).not.toBeOnTheScreen();
});

it("shows a missing division logo when the current catalogue has no artwork", async () => {
  // Given a cached preview from a previous logo read and a catalogue that now omits it.
  const catalogue = Promise.withResolvers<Response>();
  mockFetch.mockImplementation((url, options) =>
    String(url).includes("/divisions?")
      ? catalogue.promise
      : respond(url, options),
  );
  await renderEditor("divisions");
  const oldLogo = "data:image/png;base64,b2xk";
  const logoKey = getGetDivisionLogoQueryKey(divisionId);
  client.setQueryData(logoKey, oldLogo);

  // When
  await act(() => catalogue.resolve(json({ items: [division] })));

  // Then
  expect(
    await screen.findByRole("image", {
      name: `Logo absent : ${division.name}`,
    }),
  ).toBeOnTheScreen();
  expect(client.getQueryData(logoKey)).toBe(oldLogo);
  expect(
    mockFetch.mock.calls.some(([url]) => String(url).endsWith("/logo")),
  ).toBe(false);
});

it("submits a complete pool override directly and excludes inactive choices", async () => {
  // Given
  jest.spyOn(Alert, "alert");
  mockFetch.mockImplementation((url, options) => {
    if (options?.method === "PUT") {
      stored = {
        ...stored,

        setting: { divisionId, format: "4x4", gender: "mixed" },
      };
      return Promise.resolve(json(stored));
    }
    return respond(url, options);
  });
  const user = userEvent.setup();
  await renderEditor();
  await screen.findByRole("radio", { name: "Du pack", checked: true });
  expect(screen.getByRole("button", { name: "Enregistrer" })).toBeDisabled();

  // When
  await user.press(screen.getByRole("radio", { name: "Personnalisé" }));
  expect(
    screen.getByRole("radio", { name: "Personnalisé", checked: true }),
  ).toBeOnTheScreen();
  expect(
    screen.getByRole("radio", { name: "Du pack", checked: false }),
  ).toBeOnTheScreen();
  await user.press(await screen.findByRole("button", { name: "Division" }));
  await user.press(await screen.findByRole("radio", { name: "National 2" }));
  await screen.findByRole("button", { name: "Division" });
  await user.press(await screen.findByRole("button", { name: "Format" }));
  await user.press(await screen.findByRole("radio", { name: "4 × 4" }));
  await screen.findByRole("button", { name: "Format" });
  await user.press(await screen.findByRole("button", { name: "Genre" }));
  await user.press(await screen.findByRole("radio", { name: "Mixte" }));
  await screen.findByRole("button", { name: "Genre" });
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));
  // Then
  expect(screen.queryByRole("radio", { name: "Inactive" })).toBeNull();
  expect(Alert.alert).not.toHaveBeenCalled();
  await waitFor(() =>
    expect(mockFetch).toHaveBeenCalledWith(
      expect.stringContaining(`/pools/${id}/classification`),
      expect.objectContaining({
        method: "PUT",
        body: JSON.stringify({
          classification: { divisionId, format: "4x4", gender: "mixed" },
        }),
      }),
    ),
  );
  await screen.findByText("Mapping des poules");
  expect(
    screen.queryByRole("button", { name: "Enregistrer" }),
  ).not.toBeOnTheScreen();
});

it("saves its older classification draft after a newer read without rereading", async () => {
  // Given
  stored.setting = classification;
  const user = userEvent.setup();
  await renderEditor();
  await user.press(await screen.findByRole("button", { name: "Format" }));
  await user.press(await screen.findByRole("radio", { name: "4 × 4" }));
  await screen.findByRole("button", { name: "Format" });
  stored = { ...stored, setting: { ...classification, format: "2x2" } };

  // When
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

  // Then
  await waitFor(() =>
    expect(client.getQueryData(getGetPoolClassificationQueryKey(id))).toEqual(
      stored,
    ),
  );
  expect(
    screen.queryByRole("button", { name: "Relire la classification" }),
  ).not.toBeOnTheScreen();
  expect(
    screen.getByRole("button", { name: "Format" }),
  ).toHaveAccessibilityValue({ text: "4\u00a0×\u00a04" });
  expect(screen.getByRole("button", { name: "Enregistrer" })).toBeEnabled();
  expect(
    mockFetch.mock.calls.every(([, options]) => options?.method === "GET"),
  ).toBe(true);

  mockFetch.mockImplementation((url, options) => {
    if (options?.method === "PUT") {
      stored = { ...stored, setting: { ...classification, format: "4x4" } };
      return Promise.resolve(json(stored));
    }
    return respond(url, options);
  });

  // When
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));

  // Then
  await waitFor(() => expect(stored.setting?.format).toBe("4x4"));
  const write = mockFetch.mock.calls.find(
    ([, options]) => options?.method === "PUT",
  );
  expect(JSON.parse(String(write?.[1]?.body))).toEqual({
    classification: { ...classification, format: "4x4" },
  });
});

async function showInactiveDivisions(user: ReturnType<typeof userEvent.setup>) {
  await user.press(screen.getByRole("button", { name: "Filtres" }));
  await user.press(await screen.findByRole("radio", { name: "Inactives" }));
}

it("resets the inactive filter before offering refresh for a genuinely empty catalogue", async () => {
  // Given
  let listed = false;
  mockFetch.mockImplementation((url, options) =>
    String(url).includes("/divisions?")
      ? Promise.resolve(json({ items: listed ? [division] : [] }))
      : respond(url, options),
  );
  const user = userEvent.setup();
  await renderEditor("divisions");
  await screen.findByText("Pas de division active");
  await showInactiveDivisions(user);
  await screen.findByText("Aucune division pour ces critères");
  expect(screen.queryByRole("button", { name: "Actualiser" })).toBeNull();

  // When
  await user.press(
    screen.getByRole("button", { name: "Effacer les critères" }),
  );
  await screen.findByText("Pas de division active");
  expect(screen.getByRole("button", { name: "Filtres" })).toBeEnabled();
  listed = true;
  expect(screen.queryByLabelText("Actualiser les données")).toBeNull();
  await user.press(screen.getByRole("button", { name: "Actualiser" }));

  // Then
  expect(
    await screen.findByRole("link", { name: "National 2" }),
  ).toBeOnTheScreen();
  expect(screen.getByLabelText("Rechercher une division")).toHaveDisplayValue(
    "",
  );
  expect(
    screen.queryByRole("button", { name: "Effacer les critères" }),
  ).toBeNull();
});

it("blocks Back during a pack save, then closes the sheet and refreshes Mapping after acknowledgement", async () => {
  // Given
  stored.setting = classification;
  const alert = jest.spyOn(Alert, "alert");
  const accepted = {
    ...classification,
    format: "4x4",
    gender: "mixed",
  } as const;
  const response = Promise.withResolvers<Response>();
  mockFetch.mockImplementation((url, options) =>
    options?.method === "PUT" ? response.promise : respond(url, options),
  );
  const user = userEvent.setup();
  await renderEditor("pack");
  const packsKey = getListMappingPacksQueryKey({ seasonId: inactiveId });
  const detailKey = getGetMappingPackQueryKey(id);
  const packs = { items: [], page: 0, hasNext: false };
  client.setQueryData(packsKey, packs);
  client.setQueryData(detailKey, { ...packs, pack: { id } });
  await user.press(await screen.findByRole("button", { name: "Format" }));
  await user.press(await screen.findByRole("radio", { name: "4 × 4" }));
  await user.press(await screen.findByRole("button", { name: "Genre" }));
  await user.press(await screen.findByRole("radio", { name: "Mixte" }));

  // When
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));

  // Then: system Back has the same pending protection as the close action.
  try {
    await screen.findByRole("button", { name: "Enregistrer", busy: true });
    expect(screen.getByRole("button", { name: "Fermer" })).toBeDisabled();
    await act(() => router.back());
    expect(
      screen.getByRole("button", { name: "Enregistrer", busy: true }),
    ).toBeOnTheScreen();
    expect(alert).not.toHaveBeenCalled();
  } finally {
    stored = { id, setting: accepted, effective: accepted };
    await act(() => response.resolve(json(stored)));
  }
  await screen.findByText("Mapping des poules");
  expect(await screen.findAllByRole("alert")).toHaveLength(1);
  expect(screen.getByRole("alert")).toHaveTextContent(
    "Classification du pack enregistrée",
  );
  expect(
    screen.queryByRole("button", { name: "Enregistrer" }),
  ).not.toBeOnTheScreen();
  expect(alert).not.toHaveBeenCalled();
  expect(mockFetch).toHaveBeenCalledWith(
    expect.stringContaining(`/packs/${id}/classification`),
    expect.objectContaining({
      method: "PUT",
      body: JSON.stringify({ classification: accepted }),
    }),
  );
  expect(client.getQueryState(packsKey)?.isInvalidated).toBe(true);
  expect(client.getQueryState(detailKey)?.isInvalidated).toBe(true);
});

it("keeps a new sheet open when a previous visit's save is acknowledged", async () => {
  // Given
  stored.setting = classification;
  jest.spyOn(Alert, "alert");
  const response = Promise.withResolvers<Response>();
  mockFetch.mockImplementation((url, options) =>
    options?.method === "PUT" ? response.promise : respond(url, options),
  );
  const user = userEvent.setup();
  await renderEditor();
  await user.press(await screen.findByRole("button", { name: "Format" }));
  await user.press(await screen.findByRole("radio", { name: "4 × 4" }));
  await user.press(await screen.findByRole("button", { name: "Enregistrer" }));
  await waitFor(() =>
    expect(mockFetch).toHaveBeenCalledWith(
      expect.stringContaining(`/pools/${id}/classification`),
      expect.objectContaining({ method: "PUT" }),
    ),
  );
  await act(() => router.push("/editor?visit=new"));
  await screen.findByRole("button", { name: "Enregistrer", busy: false });

  // When
  const accepted = { ...classification, format: "4x4" } as const;
  stored = { id, setting: accepted, effective: accepted };
  await act(() => response.resolve(json(stored)));

  // Then
  await waitFor(() =>
    expect(client.getQueryData(getGetPoolClassificationQueryKey(id))).toEqual(
      stored,
    ),
  );
  expect(screen.getByRole("button", { name: "Enregistrer" })).toBeOnTheScreen();
  expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
  await waitFor(() => expect(client.isMutating()).toBe(0));

  // Returning to the original visit restores the acknowledged classification without a dirty draft.
  await act(() => router.back());
  expect(
    await screen.findByRole("button", { name: "Format" }),
  ).toHaveAccessibilityValue({
    text: "4\u00a0×\u00a04",
  });
  expect(screen.getByRole("button", { name: "Enregistrer" })).toBeDisabled();
  await act(() => router.back());
  expect(screen).toHavePathname("/");
  expect(Alert.alert).not.toHaveBeenCalled();
});

it("retains dirty choices and displays conflicting scopes without applying a subset", async () => {
  // Given
  const initialFetch = respond;
  mockFetch.mockImplementation((url, options) =>
    options?.method === "PUT"
      ? Promise.resolve(
          json(
            {
              type: "urn:blockout:problem:classification-conflict",
              title: "Conflict",
              status: 409,
              conflictingResourceIds: [inactiveId],
            },
            409,
          ),
        )
      : initialFetch(url, options),
  );
  const user = userEvent.setup();
  await renderEditor();
  await screen.findByRole("radio", { name: "Personnalisé" });
  // When
  await user.press(screen.getByRole("radio", { name: "Personnalisé" }));
  await user.press(await screen.findByRole("button", { name: "Division" }));
  await user.press(await screen.findByRole("radio", { name: "National 2" }));
  await screen.findByRole("button", { name: "Division" });
  await user.press(await screen.findByRole("button", { name: "Format" }));
  await user.press(await screen.findByRole("radio", { name: "2 × 2" }));
  await screen.findByRole("button", { name: "Format" });
  await user.press(await screen.findByRole("button", { name: "Genre" }));
  await user.press(await screen.findByRole("radio", { name: "Masculin" }));
  await screen.findByRole("button", { name: "Genre" });
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));
  // Then
  expect(await screen.findByText(new RegExp(inactiveId))).toBeOnTheScreen();
  expect(
    screen.getByText(
      /division inactive, participations partagées ou identité d’équipe incompatible/,
    ),
  ).toBeOnTheScreen();
  expect(
    screen.getByRole("button", { name: "Format" }),
  ).toHaveAccessibilityValue({ text: "2\u00a0×\u00a02" });
  await waitFor(() =>
    expect(screen.getByRole("button", { name: "Enregistrer" })).toBeEnabled(),
  );
  expect(
    mockFetch.mock.calls.filter(([, options]) => options?.method === "PUT"),
  ).toHaveLength(1);
});

it("retains the choice when cancelling discard and closes only after confirmation", async () => {
  stored.setting = classification;
  jest.spyOn(Alert, "alert");
  const user = userEvent.setup();
  await renderEditor();
  await user.press(await screen.findByRole("button", { name: "Format" }));
  await user.press(await screen.findByRole("radio", { name: "4 × 4" }));
  await user.press(await screen.findByRole("button", { name: "Genre" }));

  await act(() => router.back());

  expect(
    await screen.findByRole("button", { name: "Format" }),
  ).toHaveAccessibilityValue({ text: "4\u00a0×\u00a04" });
  expect(Alert.alert).not.toHaveBeenCalled();

  await user.press(screen.getByRole("button", { name: "Fermer" }));
  await act(() => nativeAlertAction("Continuer la saisie")());

  expect(
    screen.getByRole("button", { name: "Format" }),
  ).toHaveAccessibilityValue({ text: "4\u00a0×\u00a04" });

  await user.press(screen.getByRole("button", { name: "Fermer" }));
  await act(() => nativeAlertAction("Abandonner")());

  await screen.findByText("Mapping des poules");
  expect(
    screen.queryByRole("button", { name: "Enregistrer" }),
  ).not.toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.some(([, options]) => options?.method === "PUT"),
  ).toBe(false);
});

it.each(["lost-response", "unknown-conflict"])(
  "preserves a %s draft without requiring recovery or replaying the request",
  async (failure) => {
    // Given
    stored.setting = classification;
    mockFetch.mockImplementation((url, options) =>
      options?.method === "PUT"
        ? failure === "lost-response"
          ? Promise.reject(new TypeError("Lost response"))
          : Promise.resolve(
              json(
                {
                  type: "urn:blockout:problem:conflict",
                  title: "Conflict",
                  status: 409,
                },
                409,
              ),
            )
        : respond(url, options),
    );
    const user = userEvent.setup();
    await renderEditor();
    await user.press(await screen.findByRole("button", { name: "Format" }));
    await user.press(await screen.findByRole("radio", { name: "4 × 4" }));
    await screen.findByRole("button", { name: "Format" });

    // When
    await user.press(screen.getByRole("button", { name: "Enregistrer" }));

    // Then
    await screen.findByText(
      "Une erreur est survenue. Veuillez réessayer plus tard.",
    );
    expect(
      screen.getByRole("button", { name: "Format" }),
    ).toHaveAccessibilityValue({ text: "4\u00a0×\u00a04" });
    await waitFor(() =>
      expect(screen.getByRole("button", { name: "Enregistrer" })).toBeEnabled(),
    );
    expect(
      screen.queryByRole("button", { name: "Relire la classification" }),
    ).not.toBeOnTheScreen();
    expect(
      mockFetch.mock.calls.filter(([, options]) => options?.method === "PUT"),
    ).toHaveLength(1);

    // When: a later save is explicit and uses the exact retained draft.
    mockFetch.mockImplementation((url, options) => {
      if (options?.method === "PUT") {
        stored = {
          ...stored,

          setting: { ...classification, format: "4x4" },
        };
        return Promise.resolve(json(stored));
      }
      return respond(url, options);
    });
    await user.press(screen.getByRole("button", { name: "Enregistrer" }));

    // Then
    await screen.findByText("Classification de la poule enregistrée");
    expect(
      screen.queryByRole("button", { name: "Enregistrer" }),
    ).not.toBeOnTheScreen();
    const writes = mockFetch.mock.calls.filter(
      ([, options]) => options?.method === "PUT",
    );
    expect(writes).toHaveLength(2);
    expect(writes[1][1]?.body).toBe(writes[0][1]?.body);
  },
);
it("uses an independent explicit activity command for its original division", async () => {
  // Given
  jest.spyOn(Alert, "alert");
  let current = division;
  mockFetch.mockImplementation((url, options) => {
    if (options?.method === "PUT") {
      current = { ...division, active: false };
    }
    return String(url).includes(`/divisions/${divisionId}`)
      ? Promise.resolve(json(current))
      : respond(url, options);
  });
  const user = userEvent.setup();
  await renderEditor("division");
  // When
  await user.press(
    await screen.findByRole("button", { name: "Désactiver la division" }),
  );
  await act(async () => nativeAlertAction("Désactiver")());
  // Then
  await waitFor(() =>
    expect(mockFetch).toHaveBeenCalledWith(
      expect.stringContaining(`/divisions/${divisionId}/activity`),
      expect.objectContaining({
        method: "PUT",
        body: JSON.stringify({ active: false }),
      }),
    ),
  );
});
it("does not grant classification reads or writes to a lifecycle-only operator", async () => {
  // Given
  permissions = { manageDivisionLifecycle: true };
  // When
  await renderEditor();
  // Then
  expect(
    await screen.findByText("Oups, une erreur est survenue"),
  ).toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.some(([url]) =>
      String(url).includes("/classification"),
    ),
  ).toBe(false);
});

it("refuses an incomplete override without opening confirmation or writing", async () => {
  // Given
  stored.effective = null;
  jest.spyOn(Alert, "alert");
  const user = userEvent.setup();
  await renderEditor();
  await screen.findByRole("radio", { name: "Personnalisé" });

  // When
  await user.press(screen.getByRole("radio", { name: "Personnalisé" }));
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));

  // Then
  expect(
    await screen.findByText("Choisissez une division active."),
  ).toBeOnTheScreen();
  expect(Alert.alert).not.toHaveBeenCalled();
  expect(
    mockFetch.mock.calls.some(([, options]) => options?.method === "PUT"),
  ).toBe(false);
});

it("keeps dirty choices through a failed ordinary refresh without retrying the write", async () => {
  // Given
  stored.setting = classification;
  const initialFetch = respond;
  let failedRead = false;
  mockFetch.mockImplementation((url, options) =>
    options?.method === "PUT" ||
    (failedRead && String(url).includes("/classification"))
      ? Promise.reject(new TypeError("Unavailable"))
      : initialFetch(url, options),
  );
  const user = userEvent.setup();
  await renderEditor();
  await screen.findByRole("button", { name: "Format" });

  // When
  await user.press(await screen.findByRole("button", { name: "Format" }));
  await user.press(await screen.findByRole("radio", { name: "4 × 4" }));
  await screen.findByRole("button", { name: "Format" });
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));
  await screen.findByText(
    "Une erreur est survenue. Veuillez réessayer plus tard.",
  );
  failedRead = true;
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

  // Then
  await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });
  expect(
    screen.queryByRole("button", { name: "Format" }),
  ).not.toBeOnTheScreen();
  expect(
    screen.queryByRole("button", { name: "Enregistrer" }),
  ).not.toBeOnTheScreen();
  failedRead = false;
  await user.press(screen.getByRole("button", { name: "Réessayer" }));
  expect(
    await screen.findByRole("button", { name: "Format" }),
  ).toHaveAccessibilityValue({ text: "4\u00a0×\u00a04" });
  expect(
    mockFetch.mock.calls.filter(([, options]) => options?.method === "PUT"),
  ).toHaveLength(1);
});

it("retries each failed dependency from the same card while preserving dirty choices", async () => {
  // Given
  stored.setting = classification;
  const classificationRead = Promise.withResolvers<Response>();
  const divisionsRead = Promise.withResolvers<Response>();
  const announce = jest.spyOn(AccessibilityInfo, "announceForAccessibility");
  const user = userEvent.setup();
  await renderEditor();
  await user.press(await screen.findByRole("button", { name: "Format" }));
  await user.press(await screen.findByRole("radio", { name: "4 × 4" }));
  mockFetch.mockImplementation((url, options) => {
    if (String(url).includes("/classification")) {
      return classificationRead.promise;
    }
    if (String(url).includes("/divisions?")) {
      return divisionsRead.promise;
    }
    return respond(url, options);
  });

  // When
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");
  await act(async () =>
    classificationRead.reject(new TypeError("Unavailable")),
  );

  // Then
  await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });
  expect(
    screen.queryByRole("button", { name: "Format" }),
  ).not.toBeOnTheScreen();

  // When
  await act(async () => divisionsRead.reject(new TypeError("Unavailable")));

  // Then
  expect(
    await screen.findByRole("alert", {
      name: "Oups, une erreur est survenue",
    }),
  ).toBeOnTheScreen();
  expect(screen.getAllByRole("alert")).toHaveLength(1);
  expect(announce).not.toHaveBeenCalled();
  expect(
    screen.queryByRole("button", { name: "Format" }),
  ).not.toBeOnTheScreen();
  expect(
    screen.queryByRole("button", { name: "Enregistrer" }),
  ).not.toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.some(([, options]) => options?.method === "PUT"),
  ).toBe(false);

  // When: the shared card retries its failed read without replaying the other dependency.
  mockFetch.mockClear().mockImplementation(respond);
  await user.press(screen.getByRole("button", { name: "Réessayer" }));

  // Then
  await waitFor(() =>
    expect(screen.getByRole("button", { name: "Réessayer" })).toBeEnabled(),
  );
  expect(screen.getAllByRole("alert")).toHaveLength(1);
  expect(
    screen.queryByRole("button", { name: "Enregistrer" }),
  ).not.toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.map(([url]) => new URL(String(url)).pathname),
  ).toEqual([`/administration/pools/${id}/classification`]);

  // When: the other failed dependency now owns the same card's safe Retry.
  await user.press(screen.getByRole("button", { name: "Réessayer" }));

  // Then
  await waitFor(() =>
    expect(screen.getByRole("button", { name: "Enregistrer" })).toBeEnabled(),
  );
  expect(
    screen.getByRole("button", { name: "Format" }),
  ).toHaveAccessibilityValue({ text: "4\u00a0×\u00a04" });
  expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.some(([, options]) => options?.method === "PUT"),
  ).toBe(false);
});

/** Exposes real account refresh and keeps protected-route fixture mutations free of detached GC timers. */
function PermissionRefresh() {
  const cache = useQueryClient();
  useLayoutEffect(() => {
    cache.setMutationDefaults([], { gcTime: Infinity });
  }, [cache]);
  const account = useCurrentAccount();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel="Relire les permissions"
      onPress={() => void account.refetch()}
    >
      <Text>
        {account.isSuccess ? "Permissions connues" : "Permissions en attente"}
      </Text>
    </Pressable>
  );
}

/** Real root, recovery and operational layouts exercise sporting authorization; ordinary content remains a scoped route probe. */
async function openRoutes() {
  return renderRouter(
    {
      _layout: () => <RootLayout />,
      access: PermissionRefresh,
      onboarding: OnboardingRoute,
      "(ordinary)/_layout": () => (
        <Stack screenOptions={{ headerShown: false }} />
      ),
      "(ordinary)/index": () => (
        <>
          <NavigationLink
            href={{
              pathname: "/administration/classification/[kind]/[id]",
              params: { kind: "pool", id },
            }}
            label="Modifier la classification"
          />
          <PermissionRefresh />
        </>
      ),
      "(recovery)/_layout": RecoveryLayout,
      "(recovery)/sign-in": () => null,
      "(operations)/_layout": () => (
        <>
          <OperationsLayout />
          <PermissionRefresh />
        </>
      ),
      "(operations)/administration/maintenance": () => (
        <Text>Maintenance route</Text>
      ),
      "(operations)/administration/application-versions": () => (
        <Text>Versions route</Text>
      ),
      "(operations)/collection": () => <Text>Collection route</Text>,
      "(operations)/administration/presentation/[kind]/[id]": () => (
        <Text>Presentation route</Text>
      ),
      "(operations)/administration/index": () => (
        <AdministrationScreen admitted />
      ),
      "(operations)/administration/classification/[kind]/[id]":
        ClassificationRoute,
      "(operations)/administration/mapping/index": () => null,
      "(operations)/administration/mapping/[packId]": () => null,
      "(operations)/administration/mapping/filters": () => null,
      "(operations)/administration/divisions/index": DivisionsRoute,
      "(operations)/administration/divisions/filters": DivisionFiltersRoute,
      "(operations)/administration/divisions/[id]": DivisionRoute,
      "(operations)/administration/divisions/new": CreateDivisionRoute,
    },
    { initialUrl: "/" },
  );
}

it("drops the local classification draft when its protected route is removed", async () => {
  // Given
  permissions = { manageSportingClassification: true };
  stored.setting = classification;
  const user = userEvent.setup();
  await openRoutes();
  await user.press(
    await screen.findByRole("link", { name: "Modifier la classification" }),
  );
  await user.press(await screen.findByRole("button", { name: "Format" }));
  await user.press(await screen.findByRole("radio", { name: "4 × 4" }));
  await screen.findByRole("button", { name: "Format" });

  // When
  permissions = {};
  await user.press(
    await screen.findByRole("button", { name: "Relire les permissions" }),
  );

  // Then
  await waitFor(() =>
    expect(
      screen.queryByRole("button", { name: "Format" }),
    ).not.toBeOnTheScreen(),
  );

  // When
  permissions = { manageSportingClassification: true };
  await user.press(
    await screen.findByRole("button", { name: "Relire les permissions" }),
  );
  await user.press(
    await screen.findByRole("link", { name: "Modifier la classification" }),
  );

  // Then
  expect(
    await screen.findByRole("button", { name: "Format" }),
  ).toHaveAccessibilityValue({ text: "6\u00a0×\u00a06" });
  expect(
    mockFetch.mock.calls.some(([, options]) => options?.method === "PUT"),
  ).toBe(false);
});
it("admits the divisions administration destination for the lifecycle grant alone", async () => {
  // Given
  permissions = { manageDivisionLifecycle: true };
  const user = userEvent.setup();
  await openRoutes();
  await screen.findByRole("button", { name: "Relire les permissions" });

  // When
  await screen.findByText("Permissions connues");
  await act(async () => router.push("/administration"));
  await user.press(await screen.findByRole("link", { name: "Divisions" }));

  // Then
  await screen.findByRole("header", { name: "Divisions" });
  expect(
    await screen.findByRole("button", { name: "Créer une division" }),
  ).toBeEnabled();
  expect(screen.queryByText("Modifier la présentation")).not.toBeOnTheScreen();
});

it.each(["classification", "activity"])(
  "invalidates a previously loaded club team list after accepted %s",
  async (operation) => {
    // Given
    if (operation === "classification") {
      stored.setting = classification;
    }
    const clubKey = getListClubTeamsQueryKey(id, { seasonId: inactiveId });
    jest.spyOn(Alert, "alert");
    let accepted = false;
    mockFetch.mockImplementation((url, options) => {
      if (options?.method === "PUT") {
        accepted = true;
        return Promise.resolve(
          json(
            operation === "activity"
              ? { ...division, active: false }
              : { ...stored },
          ),
        );
      }
      return accepted &&
        operation === "activity" &&
        String(url).includes("/divisions?")
        ? Promise.resolve(json({ items: [{ ...division, active: false }] }))
        : respond(url, options);
    });
    const user = userEvent.setup();
    await renderEditor(operation === "activity" ? "division" : "pool");
    client.setQueryData(clubKey, { seasonId: inactiveId, items: [] });

    // When
    if (operation === "activity") {
      await user.press(
        await screen.findByRole("button", { name: "Désactiver la division" }),
      );
    } else {
      await user.press(await screen.findByRole("button", { name: "Format" }));
      await user.press(await screen.findByRole("radio", { name: "4 × 4" }));
      await user.press(
        await screen.findByRole("button", { name: "Enregistrer" }),
      );
    }
    if (operation === "activity") {
      await act(async () => nativeAlertAction("Désactiver")());
    }

    // Then
    if (operation === "activity") {
      await screen.findByText(
        "Division désactivée. L’historique est conservé.",
      );
    }
    await waitFor(() =>
      expect(client.getQueryState(clubKey)?.isInvalidated).toBe(true),
    );
    expect(
      publicClient.getQueryState(["/application-access"])?.isInvalidated,
    ).toBe(false);
  },
);

it("retains dirty choices when the server refuses a direct save", async () => {
  // Given
  stored.setting = classification;
  mockFetch.mockImplementation((url, options) =>
    options?.method === "PUT"
      ? Promise.resolve(json({ title: "Forbidden", status: 403 }, 403))
      : respond(url, options),
  );
  const user = userEvent.setup();
  await renderEditor();
  await user.press(await screen.findByRole("button", { name: "Format" }));
  await user.press(await screen.findByRole("radio", { name: "4 × 4" }));
  await screen.findByRole("button", { name: "Format" });

  // When
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));

  // Then
  await screen.findByText(
    "Une erreur est survenue. Veuillez réessayer plus tard.",
  );
  expect(
    screen.getByRole("button", { name: "Format" }),
  ).toHaveAccessibilityValue({ text: "4\u00a0×\u00a04" });
  expect(
    mockFetch.mock.calls.filter(([, options]) => options?.method === "PUT"),
  ).toHaveLength(1);
});

it("shows current activity on reentry for an operator with classification permission only", async () => {
  // Given
  permissions = { manageSportingClassification: true };
  let active = true;
  mockFetch.mockImplementation((url, options) =>
    String(url).includes("/divisions?")
      ? Promise.resolve(
          json({
            items: [{ ...division, active }],
          }),
        )
      : respond(url, options),
  );
  const user = userEvent.setup();
  await openRoutes();
  await screen.findByText("Permissions connues");
  await act(async () => router.push("/administration/divisions"));
  await screen.findByText("National 2");

  // When
  await act(async () => router.back());
  active = false;
  await user.press(
    await screen.findByRole("button", { name: "Relire les permissions" }),
  );
  await act(async () => router.push("/administration/divisions"));
  await waitFor(() =>
    expect(
      mockFetch.mock.calls.filter(([url]) =>
        String(url).includes("/divisions?"),
      ),
    ).toHaveLength(2),
  );

  // Then
  await screen.findByText("Pas de division active");
  // When
  await showInactiveDivisions(user);
  // Then
  expect(await screen.findByText("National 2")).toBeOnTheScreen();
  expect(
    screen.queryByRole("button", { name: "Désactiver la division" }),
  ).not.toBeOnTheScreen();
});

it("matches local division names without case or accents while keeping the typed draft", async () => {
  // Given
  mockFetch.mockImplementation((url, options) =>
    String(url).includes("/divisions?")
      ? Promise.resolve(
          json({
            items: [division, { ...division, id: inactiveId, name: "Élite" }],
          }),
        )
      : respond(url, options),
  );
  const user = userEvent.setup();
  await renderEditor("divisions");
  await screen.findByRole("link", { name: "National 2" });
  const field = screen.getByLabelText("Rechercher une division");

  // When
  await user.type(field, " elite ");

  // Then
  expect(screen.getByRole("link", { name: "Élite" })).toBeOnTheScreen();
  expect(screen.queryByRole("link", { name: "National 2" })).toBeNull();
  expect(field).toHaveDisplayValue(" elite ");
});

it("filters division names within the selected activity catalogue without exposing lifecycle commands on cards", async () => {
  // Given
  const user = userEvent.setup();
  await renderEditor("divisions");
  await screen.findByRole("link", { name: "National 2" });

  // When
  await user.type(screen.getByLabelText("Rechercher une division"), "national");
  await showInactiveDivisions(user);

  // Then
  expect(
    await screen.findByText("Aucune division pour ces critères"),
  ).toBeOnTheScreen();
  expect(
    screen.queryByRole("button", { name: "Désactiver la division" }),
  ).not.toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.some(([, options]) => options?.method === "PUT"),
  ).toBe(false);
});

it("hides failed catalogue rows through Retry while retaining criteria and independent creation", async () => {
  // Given
  const user = userEvent.setup();
  await renderEditor("divisions");
  await screen.findByRole("link", { name: "National 2" });
  await showInactiveDivisions(user);
  await user.type(screen.getByLabelText("Rechercher une division"), "inact");
  await screen.findByRole("link", { name: "Inactive" });
  mockFetch.mockImplementation((url, options) =>
    String(url).includes("/divisions?")
      ? Promise.resolve(json({ title: "Unavailable", status: 503 }, 503))
      : respond(url, options),
  );

  // When
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

  // Then
  await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });
  expect(
    screen.queryByRole("link", { name: "Inactive" }),
  ).not.toBeOnTheScreen();
  expect(
    screen.getByRole("button", { name: "Créer une division" }),
  ).toBeEnabled();
  expect(screen.getByLabelText("Rechercher une division")).toHaveDisplayValue(
    "inact",
  );
  expect(
    screen.getByRole("button", { name: "Filtres actifs" }),
  ).toBeOnTheScreen();
  expect(
    screen.queryByLabelText("Actualiser les données"),
  ).not.toBeOnTheScreen();
  const catalogue = Promise.withResolvers<Response>();
  mockFetch.mockClear();
  mockFetch.mockImplementation((url, options) =>
    String(url).includes("/divisions?")
      ? catalogue.promise
      : respond(url, options),
  );

  // When
  await user.press(screen.getByRole("button", { name: "Réessayer" }));

  // Then
  expect(screen.getByRole("button", { name: "Réessayer" })).toBeBusy();
  expect(screen.queryByRole("progressbar")).not.toBeOnTheScreen();
  expect(
    screen.queryByRole("link", { name: "Inactive" }),
  ).not.toBeOnTheScreen();
  expect(
    screen.getByRole("button", { name: "Créer une division" }),
  ).toBeEnabled();
  expect(mockFetch).toHaveBeenCalledTimes(1);
  expect(mockFetch.mock.calls[0][1]?.method).toBe("GET");

  // When
  await act(() =>
    catalogue.resolve(
      json({
        items: [
          division,
          { ...division, id: inactiveId, name: "Inactive", active: false },
        ],
      }),
    ),
  );

  // Then
  expect(
    await screen.findByRole("link", { name: "Inactive" }),
  ).toBeOnTheScreen();
  expect(screen.getByLabelText("Rechercher une division")).toHaveDisplayValue(
    "inact",
  );
  expect(
    screen.getByRole("button", { name: "Filtres actifs" }),
  ).toBeOnTheScreen();
  expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
});

it("clears only division text from the field and all criteria from the card without a new read", async () => {
  // Given
  const user = userEvent.setup();
  await renderEditor("divisions");
  await screen.findByRole("link", { name: "National 2" });
  await user.type(screen.getByLabelText("Rechercher une division"), "national");
  await showInactiveDivisions(user);
  await screen.findByText("Aucune division pour ces critères");
  mockFetch.mockClear();

  // When
  await user.press(
    screen.getByRole("button", { name: "Effacer la recherche" }),
  );

  // Then
  expect(screen.getByLabelText("Rechercher une division")).toHaveDisplayValue(
    "",
  );
  expect(
    screen.getByRole("button", { name: "Filtres actifs" }),
  ).toBeOnTheScreen();
  expect(
    await screen.findByRole("link", { name: "Inactive" }),
  ).toBeOnTheScreen();
  expect(
    screen.queryByRole("link", { name: "National 2" }),
  ).not.toBeOnTheScreen();
  await user.type(screen.getByLabelText("Rechercher une division"), "national");
  await user.press(
    screen.getByRole("button", { name: "Effacer les critères" }),
  );
  expect(
    await screen.findByRole("link", { name: "National 2" }),
  ).toBeOnTheScreen();
  expect(screen.getByLabelText("Rechercher une division")).toHaveDisplayValue(
    "",
  );
  expect(screen.getByRole("button", { name: "Filtres" })).toBeEnabled();
  expect(router.canGoBack()).toBe(false);
  expect(
    mockFetch.mock.calls.filter(([url]) => String(url).includes("/divisions?")),
  ).toHaveLength(0);
  expect(
    mockFetch.mock.calls.every(([, options]) => options?.method === "GET"),
  ).toBe(true);
});

it("opens division creation from the catalogue for a lifecycle-only operator", async () => {
  // Given
  permissions = { manageDivisionLifecycle: true };
  const user = userEvent.setup();
  await openRoutes();
  await screen.findByText("Permissions connues");
  await act(async () => router.push("/administration/divisions"));

  // When
  await user.press(
    await screen.findByRole("button", { name: "Créer une division" }),
  );

  // Then
  expect(
    await screen.findByRole("header", { name: "Créer une division" }),
  ).toBeOnTheScreen();
  expect(await screen.findByLabelText("Nom de la division")).toBeOnTheScreen();
});

it("hides every classification command after a current resource refusal", async () => {
  // Given
  stored.setting = classification;
  const user = userEvent.setup();
  await renderEditor();
  await user.press(await screen.findByRole("button", { name: "Format" }));
  await user.press(await screen.findByRole("radio", { name: "4 × 4" }));
  await screen.findByRole("button", { name: "Format" });
  mockFetch.mockImplementation((url, options) =>
    String(url).includes("/classification")
      ? Promise.resolve(json({ title: "Forbidden", status: 403 }, 403))
      : respond(url, options),
  );

  // When
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

  // Then
  expect(
    await screen.findByRole("alert", {
      name: "Oups, une erreur est survenue",
    }),
  ).toBeOnTheScreen();
  expect(
    screen.queryByRole("button", { name: "Format" }),
  ).not.toBeOnTheScreen();
  expect(
    screen.queryByRole("button", { name: "Enregistrer" }),
  ).not.toBeOnTheScreen();
  expect(
    screen.getByRole("button", { name: "Format", includeHiddenElements: true }),
  ).toHaveAccessibilityValue({ text: "4\u00a0×\u00a04" });
});

it("hides every choice in an open selector after its grant is withdrawn", async () => {
  // Given
  stored.setting = classification;
  const user = userEvent.setup();
  await renderEditor();
  await user.press(await screen.findByRole("button", { name: "Format" }));
  await user.press(await screen.findByRole("radio", { name: "4 × 4" }));
  await screen.findByRole("button", { name: "Format" });
  await user.press(screen.getByRole("button", { name: "Format" }));
  await screen.findByRole("radio", { name: "4 × 4", checked: true });

  // When
  permissions = {};
  await act(async () =>
    client.refetchQueries({
      predicate: ({ queryKey }) => queryKey.includes("/accounts/me"),
    }),
  );

  // Then
  await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });
  expect(screen.queryByRole("radio", { name: "2 × 2" })).not.toBeOnTheScreen();
  expect(
    screen.getByRole("radio", {
      name: "4 × 4",
      checked: true,
      includeHiddenElements: true,
    }),
  ).toBeOnTheScreen();
});

it("blocks an open selector after an account read fails and restores the same parent draft on Retry", async () => {
  stored.setting = classification;
  const user = userEvent.setup();
  await renderEditor();
  await user.press(await screen.findByRole("button", { name: "Format" }));
  await user.press(await screen.findByRole("radio", { name: "4 × 4" }));
  await user.press(await screen.findByRole("button", { name: "Format" }));
  mockFetch.mockImplementation((url, options) =>
    String(url).endsWith("/accounts/me")
      ? Promise.resolve(json({ title: "Unavailable", status: 503 }, 503))
      : respond(url, options),
  );

  await act(() =>
    client.refetchQueries({
      predicate: ({ queryKey }) => queryKey.includes("/accounts/me"),
    }),
  );

  await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });
  expect(screen.queryByRole("radio", { name: "2 × 2" })).not.toBeOnTheScreen();
  mockFetch.mockImplementation(respond);
  await user.press(screen.getByRole("button", { name: "Réessayer" }));
  await screen.findByRole("radio", { name: "4 × 4", checked: true });
  await user.press(screen.getByRole("button", { name: "Fermer" }));
  expect(
    await screen.findByRole("button", { name: "Format" }),
  ).toHaveAccessibilityValue({ text: "4\u00a0×\u00a04" });
  expect(
    mockFetch.mock.calls.every(([, options]) => options?.method === "GET"),
  ).toBe(true);
});

it("masks the entire editor after a division selector reload fails", async () => {
  stored.setting = classification;
  mockFetch.mockImplementation((url, options) =>
    String(url).includes("/divisions?")
      ? Promise.resolve(json({ items: [] }))
      : respond(url, options),
  );
  const user = userEvent.setup();
  await renderEditor();
  await user.press(await screen.findByRole("button", { name: "Format" }));
  await user.press(await screen.findByRole("radio", { name: "4 × 4" }));
  await user.press(await screen.findByRole("button", { name: "Division" }));
  await screen.findByRole("header", { name: "Pas de division active" });
  mockFetch.mockImplementation((url, options) =>
    String(url).includes("/divisions?")
      ? Promise.resolve(json({ title: "Unavailable", status: 503 }, 503))
      : respond(url, options),
  );

  await user.press(screen.getByRole("button", { name: "Actualiser" }));

  await screen.findByRole("button", { name: "Réessayer" });
  expect(
    screen.queryByRole("header", { name: "Pas de division active" }),
  ).not.toBeOnTheScreen();
  await user.press(screen.getByRole("button", { name: "Fermer" }));
  expect(
    screen.queryByRole("radio", { name: "Du pack" }),
  ).not.toBeOnTheScreen();
  mockFetch.mockClear().mockImplementation(respond);
  await user.press(screen.getByRole("button", { name: "Réessayer" }));
  expect(
    await screen.findByRole("button", { name: "Format" }),
  ).toHaveAccessibilityValue({ text: "4\u00a0×\u00a04" });
  expect(
    mockFetch.mock.calls.map(([url, options]) => [
      new URL(String(url)).pathname,
      options?.method,
    ]),
  ).toEqual([["/administration/divisions", "GET"]]);
});

it("keeps an open format selector unavailable through a refused then failed classification reread", async () => {
  // Given
  stored.setting = classification;
  const user = userEvent.setup();
  await renderEditor();
  await user.press(await screen.findByRole("button", { name: "Format" }));
  await user.press(await screen.findByRole("radio", { name: "4 × 4" }));
  await screen.findByRole("button", { name: "Format" });
  await user.press(screen.getByRole("button", { name: "Format" }));
  await screen.findByRole("radio", { name: "4 × 4", checked: true });
  let status = 403;
  mockFetch.mockImplementation((url, options) =>
    String(url).includes("/classification")
      ? Promise.resolve(json({ title: "Read unavailable", status }, status))
      : respond(url, options),
  );
  const [classificationPath] = getGetPoolClassificationQueryKey(id);

  // When
  await act(async () =>
    client.refetchQueries({
      predicate: ({ queryKey }) => queryKey.includes(classificationPath),
    }),
  );

  // Then
  await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });
  expect(screen.queryByRole("radio", { name: "2 × 2" })).not.toBeOnTheScreen();

  // When
  status = 503;
  await act(async () =>
    client.refetchQueries({
      predicate: ({ queryKey }) => queryKey.includes(classificationPath),
    }),
  );
  // Then
  await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });
  expect(screen.queryByRole("radio", { name: "2 × 2" })).not.toBeOnTheScreen();
  expect(
    screen.getByRole("radio", {
      name: "4 × 4",
      checked: true,
      includeHiddenElements: true,
    }),
  ).toBeOnTheScreen();
});

it("uses the first-load skeleton until all consumed classification data loads", async () => {
  // Given
  stored.setting = classification;
  const catalogue = Promise.withResolvers<Response>();
  const classificationRead = Promise.withResolvers<Response>();
  mockFetch.mockImplementation((url, options) =>
    String(url).includes("/divisions?")
      ? catalogue.promise
      : String(url).includes("/classification")
        ? classificationRead.promise
        : respond(url, options),
  );

  // When
  await renderEditor();
  await act(() => classificationRead.resolve(json(stored)));

  // Then
  await screen.findByRole("progressbar");
  expect(
    screen.queryByRole("button", { name: "Enregistrer" }),
  ).not.toBeOnTheScreen();
  expect(
    screen.queryByRole("radio", { name: "Du pack" }),
  ).not.toBeOnTheScreen();

  // When
  await act(() => catalogue.resolve(json({ items: [division] })));

  // Then
  await waitFor(() =>
    expect(
      screen.getByRole("button", { name: "Division" }),
    ).toHaveAccessibilityValue({ text: "National 2" }),
  );
});

it("recovers a failed initial custom catalogue as one read without exposing a UUID or field error", async () => {
  // Given
  stored.setting = classification;
  let unavailable = true;
  mockFetch.mockImplementation((url, options) =>
    unavailable && String(url).includes("/divisions?")
      ? Promise.reject(new TypeError("Catalogue unavailable"))
      : respond(url, options),
  );
  const user = userEvent.setup();
  await renderEditor();

  // Then
  await screen.findByRole("button", { name: "Réessayer" });
  expect(screen.queryByText(new RegExp(divisionId))).not.toBeOnTheScreen();
  expect(
    screen.queryByText(/Choisissez une division active disponible/),
  ).not.toBeOnTheScreen();
  expect(screen.getByLabelText("Actualiser les données")).toBeDisabled();

  // When
  unavailable = false;
  await user.press(screen.getByRole("button", { name: "Réessayer" }));

  // Then
  expect(
    await screen.findByRole("button", { name: "Division" }),
  ).toHaveAccessibilityValue({ text: "National 2" });
  expect(
    mockFetch.mock.calls.some(([, options]) => options?.method === "PUT"),
  ).toBe(false);
});

it("keeps the complete classification form hidden through active and repeated catalogue Retry, then returns to its draft", async () => {
  stored.setting = classification;
  const user = userEvent.setup();
  await renderEditor();
  await user.press(await screen.findByRole("button", { name: "Format" }));
  await user.press(await screen.findByRole("radio", { name: "4 × 4" }));
  mockFetch.mockImplementation((url, options) =>
    String(url).includes("/divisions?")
      ? Promise.resolve(json({ title: "Unavailable", status: 503 }, 503))
      : respond(url, options),
  );

  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

  await screen.findByRole("button", { name: "Réessayer" });
  expect(
    screen.queryByRole("radio", { name: "Du pack" }),
  ).not.toBeOnTheScreen();
  expect(
    screen.queryByRole("button", { name: "Enregistrer" }),
  ).not.toBeOnTheScreen();
  const retry = Promise.withResolvers<Response>();
  mockFetch.mockImplementation((url, options) =>
    String(url).includes("/divisions?") ? retry.promise : respond(url, options),
  );
  await user.press(screen.getByRole("button", { name: "Réessayer" }));
  expect(screen.getByRole("button", { name: "Réessayer" })).toBeBusy();
  expect(screen.queryByRole("progressbar")).not.toBeOnTheScreen();
  await act(() =>
    retry.resolve(json({ title: "Unavailable", status: 503 }, 503)),
  );
  await waitFor(() =>
    expect(screen.getByRole("button", { name: "Réessayer" })).toBeEnabled(),
  );
  expect(
    screen.queryByRole("radio", { name: "Du pack" }),
  ).not.toBeOnTheScreen();
  mockFetch.mockImplementation(respond);
  await user.press(screen.getByRole("button", { name: "Réessayer" }));
  expect(
    await screen.findByRole("button", { name: "Format" }),
  ).toHaveAccessibilityValue({ text: "4\u00a0×\u00a04" });
  expect(screen.getByRole("button", { name: "Enregistrer" })).toBeEnabled();
  expect(
    mockFetch.mock.calls.some(([, options]) => options?.method === "PUT"),
  ).toBe(false);
});

it("restores pool inheritance after current settings change", async () => {
  stored.setting = classification;
  const user = userEvent.setup();
  await renderEditor();
  await user.press(await screen.findByRole("radio", { name: "Du pack" }));
  stored = { ...stored, setting: { ...classification, format: "4x4" } };
  mockFetch.mockImplementation((url, options) => {
    if (options?.method === "PUT") {
      stored = { ...stored, setting: null };
      return Promise.resolve(json(stored));
    }
    return respond(url, options);
  });

  await user.press(screen.getByRole("button", { name: "Enregistrer" }));

  await screen.findByText("Classification de la poule enregistrée");
  expect(mockFetch).toHaveBeenCalledWith(
    expect.stringContaining(`/pools/${id}/classification`),
    expect.objectContaining({
      method: "PUT",
      body: JSON.stringify({ classification: null }),
    }),
  );
});

it("treats a successfully read inactive division as field validation", async () => {
  // Given
  stored.setting = { ...classification, divisionId: inactiveId };
  jest.spyOn(Alert, "alert");
  const user = userEvent.setup();
  await renderEditor();
  await user.press(await screen.findByRole("button", { name: "Format" }));
  await user.press(await screen.findByRole("radio", { name: "4 × 4" }));

  // When
  await user.press(await screen.findByRole("button", { name: "Enregistrer" }));

  // Then
  expect(
    await screen.findByText("Choisissez une division active disponible."),
  ).toBeOnTheScreen();
  expect(Alert.alert).not.toHaveBeenCalled();
});

it("keeps an unchanged inherited classification without reading the custom catalogue", async () => {
  // Given
  const alert = jest.spyOn(Alert, "alert");
  mockFetch.mockImplementation((url, options) => {
    if (String(url).includes("/divisions?")) {
      return Promise.resolve(json({ title: "Unavailable", status: 503 }, 503));
    }
    return respond(url, options);
  });

  // When
  await renderEditor();

  // Then
  expect(
    await screen.findByRole("button", { name: "Enregistrer" }),
  ).toBeDisabled();
  expect(
    mockFetch.mock.calls.some(([, options]) => options?.method === "PUT"),
  ).toBe(false);
  expect(alert).not.toHaveBeenCalled();
  expect(
    mockFetch.mock.calls.some(([url]) => String(url).includes("/divisions?")),
  ).toBe(false);
});

it("keeps the acknowledged save when a later editor read fails and retries only the read", async () => {
  stored.setting = classification;
  let unavailable = false;
  mockFetch.mockImplementation((url, options) => {
    if (options?.method === "PUT") {
      unavailable = true;
      stored = { ...stored, setting: { ...classification, format: "4x4" } };
      return Promise.resolve(json(stored));
    }
    return unavailable && String(url).includes("/classification")
      ? Promise.resolve(json({ title: "Unavailable", status: 503 }, 503))
      : respond(url, options);
  });
  const user = userEvent.setup();
  await renderEditor();
  await user.press(await screen.findByRole("button", { name: "Format" }));
  await user.press(await screen.findByRole("radio", { name: "4 × 4" }));

  await user.press(screen.getByRole("button", { name: "Enregistrer" }));

  await screen.findByText("Classification de la poule enregistrée");
  await screen.findByText("Mapping des poules");
  await act(() => router.push("/editor"));
  await screen.findByRole("button", { name: "Réessayer" });
  expect(
    screen.queryByRole("button", { name: "Enregistrer" }),
  ).not.toBeOnTheScreen();

  unavailable = false;
  await user.press(screen.getByRole("button", { name: "Réessayer" }));

  expect(
    await screen.findByRole("button", { name: "Format" }),
  ).toHaveAccessibilityValue({ text: "4\u00a0×\u00a04" });
  expect(
    mockFetch.mock.calls.filter(([, options]) => options?.method === "PUT"),
  ).toHaveLength(1);
});
