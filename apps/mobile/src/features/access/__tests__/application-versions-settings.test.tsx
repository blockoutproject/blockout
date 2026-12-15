import { fetch as expoFetch } from "expo/fetch";
import { useLayoutEffect } from "react";
import type { PropsWithChildren } from "react";
import { accountResponse } from "@/features/accounts/test-support/account-response";
import { TECHNICAL_ERROR } from "@/shared/components/error-copy";
import { AccountFeedbackProvider } from "@/features/accounts/test-support/account-feedback-provider";
import { applicationAccessResponse as mockApplicationAccessResponse } from "@/shared/api/test-support/application-access";
import { ApplicationAccessProvider } from "../queries/use-application-access";
import { AccessibilityInfo, Alert, Dimensions, Linking } from "react-native";
import {
  QueryClientProvider,
  useQueryClient,
  type QueryClient,
} from "@tanstack/react-query";
import {
  cleanup,
  act,
  render,
  screen,
  userEvent,
  waitFor,
  fireEvent,
  within,
} from "@testing-library/react-native";
import { createQueryClient } from "@/shared/query/query-client";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { AccountSessionProvider } from "@/features/accounts/session/account-session-provider";
import { initializeV2Installation } from "@/features/onboarding/initialize-v2-installation";
import {
  credentialsFor,
  mockAuth0,
} from "@/features/accounts/test-support/native-auth0";
import { getGetApplicationVersionSettingsQueryKey } from "../../../../.generated/mobile";
import type { ApplicationVersionsResponse } from "../../../../.generated/schemas/index.zod";
import { ApplicationVersionsSettingsScreen } from "../screens/application-versions-settings-screen";
import ApplicationVersionsRoute from "@/app/(operations)/administration/application-versions";

// The upstream native-insets double gives the modal its own real React contexts in Jest.
jest.mock(
  "react-native-safe-area-context",
  () => jest.requireActual("react-native-safe-area-context/jest/mock").default,
);
jest.mock("react-native-keyboard-controller", () =>
  jest.requireActual("react-native-keyboard-controller/jest"),
);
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
  useNavigation: () => ({ isFocused: () => true }),
  usePreventRemove: () => () => {},
  useRouter: () => ({ canGoBack: () => true, back: jest.fn() }),
}));
jest.mock("expo/fetch", () => ({
  fetch: jest.fn((url: RequestInfo | URL, options?: RequestInit) =>
    String(url).endsWith("/application-access")
      ? Promise.resolve(Response.json(mockAccessResponse))
      : mockFetch(url, options),
  ),
}));
const mockFetch = jest.fn<
  Promise<Response>,
  [RequestInfo | URL, RequestInit?]
>();
let mockAccessResponse = mockApplicationAccessResponse();
let client: QueryClient;
let publicClient = createQueryClient();
const environment = { ...process.env };
const initial = {
  ios: {
    minimumVersion: "2.0.0",
    storeUrl: "https://apps.apple.com/fr/app/blockout/id123456789",
  },
  android: {
    minimumVersion: "1.9.0",
    storeUrl:
      "https://play.google.com/store/apps/details?id=com.blockoutproject.blockout",
  },
  message: "Message préparé",
} satisfies ApplicationVersionsResponse;
const account = accountResponse({
  accountId: "00000000-0000-4000-8000-000000000185",
  username: "Operator_185",
  email: "operator@example.invalid",
  permissions: { manageApplicationVersions: true },
});
let stored: ApplicationVersionsResponse = { ...initial };
beforeEach(() => {
  jest.spyOn(Alert, "alert").mockImplementation(() => {});
  publicClient = createQueryClient();
  mockAccessResponse = mockApplicationAccessResponse();
  stored = { ...initial };
  Object.assign(process.env, {
    EXPO_PUBLIC_AUTH0_DOMAIN: "identity.example.invalid",
    EXPO_PUBLIC_AUTH0_CLIENT_ID: "mobile-test",
    EXPO_PUBLIC_API_URL: "https://api.example.invalid",
  });
  jest.mocked(initializeV2Installation).mockResolvedValue();
  mockAuth0.hasValidCredentials.mockReset().mockResolvedValue(true);
  mockAuth0.getCredentials
    .mockReset()
    .mockResolvedValue(credentialsFor("auth0|operator"));
  mockAuth0.clearCredentials.mockReset().mockResolvedValue();
  mockFetch
    .mockReset()
    .mockImplementation(async (url) =>
      json(String(url).endsWith("/accounts/me") ? account : stored),
    );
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

/** Supplies real Query/session/theme owners; only native credentials and HTTP are controlled. */
async function renderSettings(content = <ApplicationVersionsSettingsScreen />) {
  return render(content, {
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
  });
}

/** Returns a real Fetch representation consumed by the canonical generated schema. */
function json(value: unknown, status = 200) {
  return new Response(JSON.stringify(value), {
    status,
    headers: {
      "Content-Type":
        status === 200 ? "application/json" : "application/problem+json",
    },
  });
}

it("shows loading without publishing defaults, then retries a failed initial read", async () => {
  // Given
  const user = userEvent.setup();
  const response = Promise.withResolvers<Response>();
  mockFetch.mockImplementation((url) =>
    String(url).endsWith("/accounts/me")
      ? Promise.resolve(json(account))
      : response.promise,
  );

  // When
  await renderSettings();

  // Then
  await waitFor(() => {
    expect(
      mockFetch.mock.calls.some(([url]) =>
        String(url).endsWith("/administration/application-versions"),
      ),
    ).toBe(true);
    expect(
      screen.getByRole("progressbar", {
        name: "Chargement des réglages de versions",
      }),
    ).toBeOnTheScreen();
  });
  expect(
    screen.getByRole("header", { name: "Versions minimales" }),
  ).toBeOnTheScreen();
  expect(
    screen.queryByRole("button", { name: "Aperçu" }),
  ).not.toBeOnTheScreen();
  expect(
    screen.queryByRole("button", { name: "Enregistrer" }),
  ).not.toBeOnTheScreen();
  expect(screen.getByLabelText("Actualiser les données")).toBeDisabled();

  // When
  await act(async () =>
    response.resolve(
      json(
        {
          type: "urn:blockout:problem:unavailable",
          title: "Unavailable",
          status: 503,
        },
        503,
      ),
    ),
  );

  // Then
  expect(
    await screen.findByText("Oups, une erreur est survenue"),
  ).toBeOnTheScreen();
  expect(screen.queryByLabelText("Message commun")).not.toBeOnTheScreen();
  expect(screen.getByLabelText("Actualiser les données")).toBeDisabled();

  // When
  mockFetch.mockImplementation(async (url) =>
    json(String(url).endsWith("/accounts/me") ? account : initial),
  );
  await user.press(screen.getByRole("button", { name: "Réessayer" }));

  // Then
  expect(await screen.findByDisplayValue(initial.message)).toBeOnTheScreen();
  expect(screen.queryByRole("progressbar")).not.toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.some(([, options]) => options?.method === "PATCH"),
  ).toBe(false);
});
it("keeps an edited platform open and the preview usable as text grows", async () => {
  // Given
  const user = userEvent.setup();
  const window = Dimensions.get("window");
  const display = Dimensions.get("screen");

  function resize(fontScale: number) {
    return act(async () =>
      Dimensions.set({
        window: { ...window, width: 320, fontScale },
        screen: { ...display, width: 320, fontScale },
      }),
    );
  }

  try {
    await resize(1);
    await renderSettings();
    await user.press(
      await screen.findByRole("button", { name: "iOS", expanded: false }),
    );
    await user.paste(screen.getByLabelText("Version minimale iOS"), "1.8.0");

    // When
    await resize(2);

    // Then
    expect(
      screen.getByRole("button", { name: "iOS", expanded: true }),
    ).toHaveAccessibilityValue({ text: "1.8.0" });
    expect(screen.getByLabelText("Version minimale iOS")).toHaveDisplayValue(
      "1.8.0",
    );
    expect(
      screen.getByRole("button", { name: "Android", expanded: false }),
    ).toHaveAccessibilityValue({ text: initial.android.minimumVersion });
    expect(screen.getByRole("button", { name: "Enregistrer" })).toBeEnabled();
    await user.press(screen.getByRole("button", { name: "Aperçu" }));
    expect(
      await screen.findByRole("header", {
        name: "Place à la nouvelle version",
      }),
    ).toBeVisible();
  } finally {
    await act(async () => Dimensions.set({ window, screen: display }));
  }
});

it("keeps the two platform summaries and draft values independent across disclosure changes", async () => {
  // Given
  const user = userEvent.setup();
  await renderSettings();
  const ios = await screen.findByRole("button", { name: "iOS" });
  const android = screen.getByRole("button", { name: "Android" });
  expect(
    screen.getByRole("header", { name: "Contenu affiché" }),
  ).toBeOnTheScreen();
  expect(ios).toHaveAccessibilityValue({ text: initial.ios.minimumVersion });
  expect(android).toHaveAccessibilityValue({
    text: initial.android.minimumVersion,
  });

  // When
  await user.press(ios);
  await user.clear(screen.getByLabelText("Version minimale iOS"));
  await user.press(android);

  // Then
  expect(ios).toHaveAccessibilityValue({ text: "Aucun minimum" });
  expect(screen.getByLabelText("Version minimale iOS")).toHaveDisplayValue("");
  expect(screen.getByLabelText("Version minimale Android")).toHaveDisplayValue(
    initial.android.minimumVersion,
  );

  // When
  await user.press(ios);

  // Then
  expect(screen.queryByLabelText("Version minimale iOS")).not.toBeOnTheScreen();
  expect(screen.getByLabelText("Version minimale Android")).toBeOnTheScreen();
  await user.press(ios);
  expect(screen.getByLabelText("Version minimale iOS")).toHaveDisplayValue("");
});

it("saves independent iOS and Android edits atomically", async () => {
  // Given
  const user = userEvent.setup();
  await renderSettings();
  await user.press(await screen.findByRole("button", { name: "iOS" }));
  await user.press(screen.getByRole("button", { name: "Android" }));
  await user.clear(screen.getByLabelText("Version minimale iOS"));
  await user.type(screen.getByLabelText("Version minimale iOS"), "1.8.0");
  await user.clear(screen.getByLabelText("URL Google Play Android"));
  await user.type(
    screen.getByLabelText("URL Google Play Android"),
    initial.android.storeUrl + "&hl=fr",
  );
  const response = Promise.withResolvers<Response>();
  mockFetch.mockImplementation(async (url, options) => {
    if (options?.method === "PATCH") {
      return response.promise;
    }
    if (String(url).endsWith("/accounts/me")) {
      return json(account);
    }
    return json(stored);
  });

  // When
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));

  // Then
  expect(
    await screen.findByRole("button", {
      name: "Enregistrer",
      busy: true,
    }),
  ).toBeDisabled();
  const writes = mockFetch.mock.calls.filter(([, o]) => o?.method === "PATCH");
  expect(writes).toHaveLength(1);
  expect(JSON.parse(String(writes[0][1]?.body))).toEqual({
    ios: { minimumVersion: "1.8.0" },
    android: { storeUrl: initial.android.storeUrl + "&hl=fr" },
  });
  expect(
    mockFetch.mock.calls.some(([url]) => String(url).includes("/maintenance")),
  ).toBe(false);

  // When
  stored = {
    ...initial,

    ios: { ...initial.ios, minimumVersion: "1.8.0" },
    android: {
      ...initial.android,
      storeUrl: initial.android.storeUrl + "&hl=fr",
    },
  };
  await act(async () => response.resolve(json(stored)));

  // Then
  await waitFor(() =>
    expect(
      screen.queryByText("Modifications non enregistrées"),
    ).not.toBeOnTheScreen(),
  );
  expect(
    screen.queryByText("Modifications non enregistrées"),
  ).not.toBeOnTheScreen();
});
it("removes a platform minimum and optional message with null while omitting the other platform", async () => {
  // Given
  const user = userEvent.setup();
  await renderSettings();
  await user.press(await screen.findByRole("button", { name: "iOS" }));
  await user.clear(screen.getByLabelText("Version minimale iOS"));
  await user.clear(screen.getByLabelText("Message commun"));
  mockFetch.mockImplementation(async () =>
    json({
      ...initial,

      ios: { ...initial.ios, minimumVersion: null },
      message: null,
    }),
  );

  // When
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));

  // Then
  await waitFor(() =>
    expect(
      screen.queryByText("Modifications non enregistrées"),
    ).not.toBeOnTheScreen(),
  );
  const write = mockFetch.mock.calls.find(([, o]) => o?.method === "PATCH");
  expect(JSON.parse(String(write?.[1]?.body))).toEqual({
    ios: { minimumVersion: null },
    message: null,
  });
  expect(
    screen.getByText(
      "Pour continuer, installez la dernière version de Blockout.",
    ),
  ).toBeOnTheScreen();
});
it.each([
  ["Version minimale iOS", "2.01.0"],
  ["Version minimale iOS", "9007199254740992.0.0"],
  ["URL App Store iOS", ""],
  [
    "URL App Store iOS",
    "https://play.google.com/store/apps/details?id=com.blockoutproject.blockout",
  ],
  [
    "URL Google Play Android",
    "https://play.google.com/store/apps/details?id=wrong.application",
  ],
  [
    "URL Google Play Android",
    initial.android.storeUrl + "&id=com.blockoutproject.blockout",
  ],
])(
  "refuses inconsistent or malformed %s without losing the draft (%s)",
  async (label, value) => {
    // Given
    const user = userEvent.setup();
    await renderSettings();
    await user.press(await screen.findByRole("button", { name: "iOS" }));
    await user.press(screen.getByRole("button", { name: "Android" }));
    await user.clear(screen.getByLabelText(label));
    if (value) {
      await user.type(screen.getByLabelText(label), value);
    }

    // When
    await user.press(screen.getByRole("button", { name: "Enregistrer" }));

    // Then
    expect(await screen.findByRole("alert")).toBeOnTheScreen();
    expect(screen.getByLabelText(label)).toHaveDisplayValue(value);
    expect(Alert.alert).not.toHaveBeenCalled();
    expect(mockFetch.mock.calls.some(([, o]) => o?.method === "PATCH")).toBe(
      false,
    );
  },
);
it.each([
  ["2.9.0", "2.10.0", true],
  ["2.10.0", "2.9.0", false],
  ["2.10.0", "2.10.0", false],
  [null, "1.0.0", true],
  ["2.10.0", "", false],
] as const)(
  "checks store acknowledgement for minimum %s → %s (required: %s)",
  async (previous, next, required) => {
    // Given
    const user = userEvent.setup();
    stored = {
      ...initial,
      ios: { ...initial.ios, minimumVersion: previous },
    };
    await renderSettings();
    await user.press(await screen.findByRole("button", { name: "iOS" }));

    // When
    await user.clear(screen.getByLabelText("Version minimale iOS"));
    if (next) {
      await user.type(screen.getByLabelText("Version minimale iOS"), next);
    }

    // Then
    const acknowledgement = screen.queryByRole("checkbox");
    if (required) {
      expect(acknowledgement).toBeOnTheScreen();
    } else {
      expect(acknowledgement).not.toBeOnTheScreen();
    }
  },
);
it("saves directly after the acknowledgement for the current raised minimum", async () => {
  // Given
  const user = userEvent.setup();
  await renderSettings();
  await user.press(await screen.findByRole("button", { name: "iOS" }));
  await user.clear(screen.getByLabelText("Version minimale iOS"));
  await user.type(screen.getByLabelText("Version minimale iOS"), "2.10.0");

  // Then
  expect(screen.getByRole("button", { name: "Enregistrer" })).toBeDisabled();

  // When
  await user.press(screen.getByRole("checkbox"));
  await user.clear(screen.getByLabelText("Version minimale iOS"));
  await user.type(screen.getByLabelText("Version minimale iOS"), "2.11.0");

  // Then
  expect(screen.getByRole("checkbox")).not.toBeChecked();
  expect(screen.getByRole("button", { name: "Enregistrer" })).toBeDisabled();

  // When
  mockFetch.mockImplementation(async (url, options) => {
    if (options?.method === "PATCH") {
      stored = {
        ...initial,

        ios: { ...initial.ios, minimumVersion: "2.11.0" },
      };
    }
    return json(String(url).endsWith("/accounts/me") ? account : stored);
  });
  await user.press(screen.getByRole("checkbox"));
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));

  // Then
  await waitFor(() =>
    expect(
      mockFetch.mock.calls.filter(([, options]) => options?.method === "PATCH"),
    ).toHaveLength(1),
  );
  expect(Alert.alert).not.toHaveBeenCalled();
  expect(screen.getByLabelText("Version minimale iOS")).toHaveDisplayValue(
    "2.11.0",
  );

  // When
  await user.clear(screen.getByLabelText("Version minimale iOS"));
  await user.type(screen.getByLabelText("Version minimale iOS"), "2.10.0");

  // Then
  expect(screen.queryByRole("checkbox")).not.toBeOnTheScreen();
  expect(screen.getByRole("button", { name: "Enregistrer" })).toBeEnabled();

  // When
  await user.clear(screen.getByLabelText("Version minimale iOS"));
  await user.type(screen.getByLabelText("Version minimale iOS"), "2.12.0");

  // Then
  expect(screen.getByRole("checkbox")).not.toBeChecked();
  expect(screen.getByRole("button", { name: "Enregistrer" })).toBeDisabled();
});
it.each([403] as const)(
  "preserves input after a %s refusal",
  async (refusal) => {
    // Given
    const user = userEvent.setup();
    await renderSettings();
    await screen.findByDisplayValue(initial.message);
    await user.clear(screen.getByLabelText("Message commun"));
    await user.type(screen.getByLabelText("Message commun"), "Mon brouillon");
    const status = refusal;
    mockFetch.mockImplementation(async (url, options) => {
      if (options?.method === "PATCH") {
        return json(
          {
            type: "urn:blockout:problem:forbidden",
            title: "Refused",
            status,
          },
          status,
        );
      }
      if (String(url).endsWith("/accounts/me")) {
        return json(account);
      }
      return json(stored);
    });

    // When
    await user.press(screen.getByRole("button", { name: "Enregistrer" }));

    // Then
    expect(
      await screen.findByText(
        "Une erreur est survenue. Veuillez réessayer plus tard.",
      ),
    ).toBeOnTheScreen();
    expect(screen.getByLabelText("Message commun")).toHaveDisplayValue(
      "Mon brouillon",
    );
    await waitFor(() =>
      expect(screen.getByRole("button", { name: "Enregistrer" })).toBeEnabled(),
    );

    // When
    await user.press(screen.getByRole("button", { name: "Enregistrer" }));

    // Then
    await waitFor(() =>
      expect(
        mockFetch.mock.calls.filter(
          ([, options]) => options?.method === "PATCH",
        ),
      ).toHaveLength(2),
    );
    const writes = mockFetch.mock.calls.filter(
      ([, options]) => options?.method === "PATCH",
    );
    expect(JSON.parse(String(writes[1][1]?.body))).toEqual({
      message: "Mon brouillon",
    });
  },
);
it("keeps a failed save editable during its normal settings refresh", async () => {
  // Given: the form and private Query owner are real; only HTTP is controlled.
  const user = userEvent.setup();
  await renderSettings();
  await screen.findByDisplayValue(initial.message);
  await user.clear(screen.getByLabelText("Message commun"));
  await user.type(
    screen.getByLabelText("Message commun"),
    "Brouillon conservé",
  );
  const refresh = Promise.withResolvers<Response>();
  mockFetch.mockImplementation(async (url, options) => {
    if (String(url).endsWith("/accounts/me")) {
      return json(account);
    }
    if (options?.method === "PATCH") {
      return json(
        { type: "about:blank", title: "Unavailable", status: 503 },
        503,
      );
    }
    return refresh.promise;
  });

  // When
  try {
    await user.press(screen.getByRole("button", { name: "Enregistrer" }));

    // Then: a pending refresh neither locks the draft nor repeats the command.
    expect(await screen.findByText(TECHNICAL_ERROR)).toBeOnTheScreen();
    expect(
      client.getQueryState(getGetApplicationVersionSettingsQueryKey())
        ?.fetchStatus,
    ).toBe("fetching");
    expect(screen.getByLabelText("Message commun")).toBeEnabled();
    expect(screen.getByRole("button", { name: "Enregistrer" })).toBeEnabled();
    expect(
      mockFetch.mock.calls.filter(([, options]) => options?.method === "PATCH"),
    ).toHaveLength(1);

    // When
    await user.press(screen.getByRole("button", { name: "Enregistrer" }));

    // Then
    expect(screen.getByLabelText("Message commun")).toHaveDisplayValue(
      "Brouillon conservé",
    );
    expect(
      mockFetch.mock.calls.filter(([, options]) => options?.method === "PATCH"),
    ).toHaveLength(2);
  } finally {
    await act(async () => refresh.resolve(json(initial)));
    await waitFor(() => {
      expect(client.isFetching()).toBe(0);
      expect(publicClient.isFetching()).toBe(0);
    });
  }
});

it("keeps an accepted save after a failed ordinary read and retries only that read", async () => {
  // Given
  const user = userEvent.setup();
  await renderSettings();
  await screen.findByDisplayValue(initial.message);
  await user.clear(screen.getByLabelText("Message commun"));
  await user.type(screen.getByLabelText("Message commun"), "Accepted copy");
  const accepted = { ...initial, message: "Accepted copy" };
  mockFetch.mockImplementation(async (url, options) => {
    if (String(url).endsWith("/accounts/me")) {
      return json(account);
    }
    if (options?.method === "PATCH") {
      return json(accepted);
    }
    throw new Error("Read unavailable after acknowledgement");
  });

  // When
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));

  // Then
  expect(
    await screen.findByRole("alert", { name: "Oups, une erreur est survenue" }),
  ).toBeOnTheScreen();
  expect(
    screen.queryByRole("alert", { name: TECHNICAL_ERROR }),
  ).not.toBeOnTheScreen();
  expect(screen.queryByLabelText("Message commun")).not.toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.filter(([, options]) => options?.method === "PATCH"),
  ).toHaveLength(1);

  // When
  mockFetch.mockImplementation(async (url) =>
    json(String(url).endsWith("/accounts/me") ? account : accepted),
  );
  await user.press(screen.getByRole("button", { name: "Réessayer" }));

  // Then
  expect(await screen.findByDisplayValue("Accepted copy")).toBeOnTheScreen();
  expect(
    screen.queryByText("Modifications non enregistrées"),
  ).not.toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.filter(([, options]) => options?.method === "PATCH"),
  ).toHaveLength(1);
});

it.each(["revoked", "unavailable"])(
  "hides the mounted draft after %s account data",
  async (outcome) => {
    // Given
    const user = userEvent.setup();
    await renderSettings();
    await screen.findByDisplayValue(initial.message);
    await user.clear(screen.getByLabelText("Message commun"));
    await user.type(screen.getByLabelText("Message commun"), "Mon brouillon");
    const accountQuery = client
      .getQueryCache()
      .findAll()
      .find((query) => query.queryKey.includes("/accounts/me"));
    if (!accountQuery) {
      throw new Error("The real current-account query is missing");
    }
    mockFetch.mockImplementation(async (url) => {
      if (String(url).endsWith("/accounts/me")) {
        if (outcome === "revoked") {
          return json({
            ...account,
            permissions: {
              manageMaintenance: true,
              bypassMaintenance: true,
            },
          });
        }
        return json(
          {
            type: "urn:blockout:problem:unavailable",
            title: "Unavailable",
            status: 503,
          },
          503,
        );
      }
      return json(stored);
    });

    // When
    await act(async () =>
      client.refetchQueries({
        queryKey: accountQuery.queryKey,
        exact: true,
      }),
    );

    // Then: retained matching data does not expose an editor with an unavailable dependency.
    if (outcome === "unavailable") {
      expect(accountQuery.state.error).toMatchObject({ status: 503 });
      expect(client.getQueryData(accountQuery.queryKey)).toEqual(account);
    }
    expect(
      await screen.findByRole("alert", {
        name: "Oups, une erreur est survenue",
      }),
    ).toBeOnTheScreen();
    expect(screen.queryByLabelText("Message commun")).not.toBeOnTheScreen();
    expect(
      screen.queryByRole("button", { name: "Enregistrer" }),
    ).not.toBeOnTheScreen();

    expect(
      mockFetch.mock.calls.some(([, options]) => options?.method === "PATCH"),
    ).toBe(false);

    // When
    mockFetch.mockImplementation(async (url) =>
      json(String(url).endsWith("/accounts/me") ? account : stored),
    );
    await act(async () =>
      client.refetchQueries({ queryKey: accountQuery.queryKey, exact: true }),
    );

    // Then
    expect(await screen.findByDisplayValue("Mon brouillon")).toBeOnTheScreen();
  },
);

it("keeps the production route closed without operational admission", async () => {
  // Given
  const route = <ApplicationVersionsRoute />;

  // When
  await renderSettings(route);

  // Then
  await screen.findByText("Oups, une erreur est survenue");
  expect(screen.queryByLabelText("Message commun")).not.toBeOnTheScreen();
});

it("preserves dirty input through older valid data and an invalid refresh response", async () => {
  // Given
  const user = userEvent.setup();
  await renderSettings();
  await screen.findByDisplayValue(initial.message);
  await user.clear(screen.getByLabelText("Message commun"));
  await user.type(screen.getByLabelText("Message commun"), "Mon brouillon");
  mockFetch.mockImplementation(async (url) =>
    json(
      String(url).endsWith("/accounts/me")
        ? account
        : { ...initial, message: "Older state" },
    ),
  );

  // When
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

  // Then
  await waitFor(() =>
    expect(screen.getByRole("button", { name: "Enregistrer" })).toBeEnabled(),
  );
  expect(screen.getByLabelText("Message commun")).toHaveDisplayValue(
    "Mon brouillon",
  );

  // When
  mockFetch.mockImplementation(async (url) =>
    json(String(url).endsWith("/accounts/me") ? account : { ios: null }),
  );
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

  // Then
  expect(
    await screen.findByRole("alert", { name: "Oups, une erreur est survenue" }),
  ).toBeOnTheScreen();
  expect(screen.queryByLabelText("Message commun")).not.toBeOnTheScreen();

  // When
  mockFetch.mockImplementation(async (url) =>
    json(String(url).endsWith("/accounts/me") ? account : stored),
  );
  await user.press(screen.getByRole("button", { name: "Réessayer" }));

  // Then
  expect(await screen.findByDisplayValue("Mon brouillon")).toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.some(([, options]) => options?.method === "PATCH"),
  ).toBe(false);
});
it("previews absent optional copy with the same fallback and preserves the draft on close", async () => {
  // Given
  const user = userEvent.setup();
  stored = {
    ...initial,
    ios: { minimumVersion: null, storeUrl: null },
    android: { minimumVersion: null, storeUrl: null },
  };
  await renderSettings();
  await screen.findByDisplayValue(initial.message);
  await user.clear(screen.getByLabelText("Message commun"));
  jest.mocked(expoFetch).mockClear();

  // When
  await user.press(screen.getByRole("button", { name: "Aperçu" }));

  // Then
  const heading = await screen.findByRole("header", {
    name: "Place à la nouvelle version",
  });
  // The form underneath also displays the fallback as field guidance.
  const [modal] = screen.container.queryAll((node) => node.type === "Modal");
  const preview = within(modal);
  expect(
    preview.getByText(
      "Pour continuer, installez la dernière version de Blockout.",
    ),
  ).toBeVisible();
  expect(
    preview.getByRole("button", { name: "Mettre à jour l’application" }),
  ).toBeDisabled();

  // When
  await user.press(preview.getByRole("button", { name: "Fermer" }));

  // Then
  expect(heading).not.toBeOnTheScreen();
  expect(screen.getByLabelText("Message commun")).toHaveDisplayValue("");
  expect(screen.getByLabelText("Message commun")).toBeEnabled();
  expect(expoFetch).not.toHaveBeenCalled();
});

it.each([
  { reducedMotion: false, animation: "slide" },
  { reducedMotion: true, animation: "none" },
])(
  "requests the native version preview animation $animation",
  async ({ reducedMotion, animation }) => {
    // Given
    jest
      .spyOn(AccessibilityInfo, "isReduceMotionEnabled")
      .mockResolvedValue(reducedMotion);
    await renderSettings();
    await screen.findByDisplayValue(initial.message);

    // When
    await userEvent.press(screen.getByRole("button", { name: "Aperçu" }));

    // Then: the native host owns the transition.
    expect(
      await screen.findByRole("header", {
        name: "Place à la nouvelle version",
      }),
    ).toBeOnTheScreen();
    const previews = screen.container.queryAll((node) => node.type === "Modal");
    expect(previews).toHaveLength(1);
    expect(previews[0]).toHaveProp("animationType", animation);
  },
);

it("opens the edited store link and keeps the unsaved draft after a native close", async () => {
  // Given
  const user = userEvent.setup();
  const open = jest.spyOn(Linking, "openURL").mockResolvedValue(undefined);
  await renderSettings();
  await user.press(await screen.findByRole("button", { name: "iOS" }));
  const field = screen.getByLabelText("URL App Store iOS");
  await user.paste(field, initial.android.storeUrl);
  jest.mocked(expoFetch).mockClear();
  await user.press(screen.getByRole("button", { name: "Aperçu" }));
  const disabled = screen.getByRole("button", {
    name: "Mettre à jour l’application",
  });
  expect(disabled).toBeDisabled();
  await user.press(disabled);
  await user.press(screen.getByRole("button", { name: "Fermer" }));
  expect(screen.queryByText("APERÇU")).toBeNull();

  // When the operator corrects the wrong-platform URL without saving.
  const link = "https://apps.apple.com/fr/app/blockout/id987654321";
  await user.paste(field, link);
  await user.paste(
    screen.getByLabelText("Message commun"),
    "Mise à jour requise",
  );
  await user.press(screen.getByRole("button", { name: "Aperçu" }));
  const [modal] = screen.container.queryAll((node) => node.type === "Modal");
  const preview = within(modal);
  expect(preview.getByText("Mise à jour requise")).toBeVisible();
  expect(open).not.toHaveBeenCalled();
  await user.press(
    preview.getByRole("button", { name: "Mettre à jour l’application" }),
  );
  expect(open.mock.calls).toEqual([[link]]);
  await fireEvent(modal, "requestClose");

  // Then
  expect(screen.queryByText("APERÇU")).toBeNull();
  expect(screen.getByLabelText("URL App Store iOS")).toHaveDisplayValue(link);
  expect(screen.getByLabelText("Message commun")).toHaveDisplayValue(
    "Mise à jour requise",
  );
  expect(screen.getByRole("button", { name: "Enregistrer" })).toBeEnabled();
  expect(expoFetch).not.toHaveBeenCalled();
});

it("shows a store failure in the native preview and retires it when the preview closes", async () => {
  // Given
  const open = jest
    .spyOn(Linking, "openURL")
    .mockRejectedValue(new Error("Store unavailable"));
  await renderSettings();
  await screen.findByDisplayValue(initial.message);
  const user = userEvent.setup();
  await user.press(screen.getByRole("button", { name: "Aperçu" }));

  // When
  await user.press(
    screen.getByRole("button", { name: "Mettre à jour l’application" }),
  );

  // Then
  const [modal] = screen.container.queryAll((node) => node.type === "Modal");
  expect(
    await within(modal).findByRole("alert", { name: TECHNICAL_ERROR }),
  ).toBeVisible();
  expect(open.mock.calls).toEqual([[initial.ios.storeUrl]]);
  expect(
    screen.getByRole("button", { name: "Mettre à jour l’application" }),
  ).toBeEnabled();

  // When
  await user.press(screen.getByRole("button", { name: "Fermer" }));
  expect(screen.queryByText("APERÇU")).toBeNull();
  await user.press(screen.getByRole("button", { name: "Aperçu" }));

  // Then
  expect(screen.getByText("APERÇU")).toBeVisible();
  expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
  expect(open).toHaveBeenCalledTimes(1);
  expect(
    mockFetch.mock.calls.some(([, request]) => request?.method === "PATCH"),
  ).toBe(false);
});

it("ignores a late store failure from a previously closed native preview", async () => {
  // Given
  const opening = Promise.withResolvers<void>();
  const open = jest
    .spyOn(Linking, "openURL")
    .mockReturnValueOnce(opening.promise);
  await renderSettings();
  await screen.findByDisplayValue(initial.message);
  const user = userEvent.setup();
  await user.press(screen.getByRole("button", { name: "Aperçu" }));
  const update = screen.getByRole("button", {
    name: "Mettre à jour l’application",
  });
  await user.press(update);
  expect(update).toBeBusy();
  expect(update).toBeDisabled();
  await user.press(update);
  expect(open.mock.calls).toEqual([[initial.ios.storeUrl]]);

  // When
  await user.press(screen.getByRole("button", { name: "Fermer" }));
  expect(screen.queryByText("APERÇU")).toBeNull();
  await user.press(screen.getByRole("button", { name: "Aperçu" }));
  expect(
    screen.getByRole("button", { name: "Mettre à jour l’application" }),
  ).toBeEnabled();
  await act(() => opening.reject(new Error("Late native failure")));

  // Then
  expect(open).toHaveBeenCalledTimes(1);
  expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
  expect(
    screen.getByRole("button", { name: "Mettre à jour l’application" }),
  ).toBeEnabled();
});

it("saves an older iOS draft after a disjoint Android update without a global edit token", async () => {
  // Given
  const user = userEvent.setup();
  await renderSettings();
  await user.press(await screen.findByRole("button", { name: "iOS" }));
  await user.clear(screen.getByLabelText("Version minimale iOS"));
  await user.type(screen.getByLabelText("Version minimale iOS"), "1.8.0");
  stored = {
    ...stored,
    android: {
      ...stored.android,
      storeUrl: "https://play.google.com/store/apps/details?id=current.android",
    },
  };
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");
  mockFetch.mockImplementation(async (url, options) => {
    if (options?.method === "PATCH") {
      const body = JSON.parse(String(options.body));
      stored = { ...stored, ios: { ...stored.ios, ...body.ios } };
      return json(stored);
    }
    return String(url).endsWith("/accounts/me") ? json(account) : json(stored);
  });

  // When
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));

  // Then
  await waitFor(() => expect(stored.ios.minimumVersion).toBe("1.8.0"));
  expect(stored.android.storeUrl).toBe(
    "https://play.google.com/store/apps/details?id=current.android",
  );
  const write = mockFetch.mock.calls.find(
    ([, options]) => options?.method === "PATCH",
  );
  expect(JSON.parse(String(write?.[1]?.body))).toEqual({
    ios: { minimumVersion: "1.8.0" },
  });
  expect(
    screen.queryByRole("button", { name: "Relire les réglages" }),
  ).toBeNull();
});
