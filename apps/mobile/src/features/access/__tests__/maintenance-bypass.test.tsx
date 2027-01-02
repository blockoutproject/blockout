import { accountResponse } from "@/features/accounts/test-support/account-response";
import { QueryClientProvider } from "@tanstack/react-query";
import {
  act,
  cleanup,
  renderHook,
  waitFor,
} from "@testing-library/react-native";
import type { PropsWithChildren } from "react";
import { getAccountPhoto, getMyAccount } from "../../../../.generated/mobile";
import { createQueryClient } from "@/shared/query/query-client";
import { applicationAccessResponse } from "@/shared/api/test-support/application-access";
import {
  AccountSessionProvider,
  useAccountSession,
} from "@/features/accounts/session/account-session-provider";
import { useProfileSave } from "@/features/accounts/api/use-profile-editing";
import { initializeV2Installation } from "@/features/onboarding/initialize-v2-installation";
import {
  credentialsFor,
  mockAuth0,
} from "@/features/accounts/test-support/native-auth0";
import { ApplicationAccessProvider } from "../queries/use-application-access";
import {
  AccessAdmissionProvider,
  useAccessAdmission,
} from "../queries/use-access-admission";
import { useOrdinaryRequest } from "../ordinary-request";
import { useCurrentAccount } from "@/features/accounts/current-account";
import { useMaintenanceSettings } from "../api/use-maintenance-settings";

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
  fetch: (url: RequestInfo | URL, options?: RequestInit) =>
    mockFetch(url, options),
}));
const mockFetch = jest.fn<
  Promise<Response>,
  [RequestInfo | URL, RequestInit?]
>();
const environment = { ...process.env };
const account = accountResponse({
  accountId: "00000000-0000-4000-8000-000000000180",
  username: "Operator",
  email: "operator@example.invalid",
  hasPhoto: true,
  permissions: { bypassMaintenance: true },
});
let client = createQueryClient();
let full = applicationAccessResponse();

beforeEach(() => {
  jest.useFakeTimers();
  Object.assign(process.env, {
    EXPO_PUBLIC_API_URL: "https://api.example.invalid",
    EXPO_PUBLIC_AUTH0_DOMAIN: "identity.example.invalid",
    EXPO_PUBLIC_AUTH0_CLIENT_ID: "mobile-test",
  });
  client = createQueryClient();
  full = applicationAccessResponse();
  full.maintenance = {
    active: true,
    message: "Maintenance",
    imageUrl: null,
  };
  jest.mocked(initializeV2Installation).mockResolvedValue();
  mockAuth0.hasValidCredentials.mockReset().mockResolvedValue(true);
  mockAuth0.getCredentials
    .mockReset()
    .mockResolvedValue(credentialsFor("auth0|operator180"));
  mockFetch.mockReset().mockImplementation(async (url) => {
    if (String(url).endsWith("/application-access")) {
      return Response.json(full);
    }
    if (String(url).endsWith("/accounts/me")) {
      return Response.json(account);
    }
    return new Response("photo", { headers: { "Content-Type": "image/png" } });
  });
});
afterEach(async () => {
  await cleanup();
  client.clear();
  // Await pending Query batches before restoring the test's real timer environment.
  await act(async () => jest.runOnlyPendingTimersAsync());
  jest.useRealTimers();
  process.env = { ...environment };
});

/** Mounts the production access/session composition; only native identity and HTTP I/O are controlled. */
function Providers({ children }: Readonly<PropsWithChildren>) {
  return (
    <QueryClientProvider client={client}>
      <ApplicationAccessProvider>
        <AccountSessionProvider>
          <AccessAdmissionProvider>{children}</AccessAdmissionProvider>
        </AccountSessionProvider>
      </ApplicationAccessProvider>
    </QueryClientProvider>
  );
}

/** Exposes existing business hooks so scenarios can exercise generated calls and real provider state together. */
function renderAccessHooks() {
  return renderHook(
    () => ({
      ordinary: useOrdinaryRequest(),
      access: useAccessAdmission(),
      session: useAccountSession(),
      profileSave: useProfileSave(account.accountId),
      account: useCurrentAccount(),
    }),
    { wrapper: Providers },
  );
}

it("does not admit the public from a successful partial management read", async () => {
  // Given
  const complete = Promise.withResolvers<Response>();
  mockFetch.mockImplementation(async (url) => {
    if (String(url).endsWith("/application-access")) {
      return complete.promise;
    }
    if (String(url).endsWith("/accounts/me")) {
      return Response.json({
        ...account,
        permissions: { manageMaintenance: true },
      });
    }
    return Response.json(full.maintenance);
  });

  // When
  const { result } = await renderHook(
    () => ({
      access: useAccessAdmission(),
      settings: useMaintenanceSettings(),
    }),
    { wrapper: Providers },
  );
  await waitFor(() =>
    expect(result.current.settings.query.isSuccess).toBe(true),
  );

  // Then
  expect(result.current.access.query.data).toBeUndefined();
  expect(result.current.access.ordinary).toBe(false);
  expect(result.current.access.operations).toBe(false);

  // When
  await act(async () =>
    complete.resolve(Response.json(applicationAccessResponse())),
  );

  // Then
  await waitFor(() => expect(result.current.access.ordinary).toBe(true));
});

it("retains complete data but closes ordinary presentation after a failed complete recheck", async () => {
  // Given
  full = applicationAccessResponse();
  const { result } = await renderAccessHooks();
  await waitFor(() => expect(result.current.access.ordinary).toBe(true));
  mockFetch.mockImplementation(async (url) => {
    if (String(url).endsWith("/application-access")) {
      throw new Error("Complete read unavailable");
    }
    return Response.json(account);
  });

  // When
  await act(async () => {
    void result.current.access.retry();
    await jest.advanceTimersByTimeAsync(8_000);
  });

  // Then
  expect(result.current.access.ordinary).toBe(false);
  expect(result.current.access.gate).toBe("unavailable");
  expect(result.current.access.query.data).toEqual(full);

  // When
  mockFetch.mockImplementation(async (url) =>
    Response.json(String(url).endsWith("/accounts/me") ? account : full),
  );
  await act(async () => {
    await result.current.access.retry();
  });

  // Then
  await waitFor(() => expect(result.current.access.ordinary).toBe(true));
});

it("retains a known operator through technical failure but withdraws refused authority", async () => {
  // Given
  const { result } = await renderAccessHooks();
  await waitFor(() => expect(result.current.access.canBypass).toBe(true));
  mockFetch.mockImplementation(async (url) => {
    if (String(url).endsWith("/accounts/me")) {
      return new Response(null, { status: 500 });
    }
    return Response.json(full);
  });

  // When
  await act(async () => {
    void result.current.access.retry();
    await jest.advanceTimersByTimeAsync(8_000);
  });

  // Then
  expect(result.current.access.operations).toBe(true);
  expect(result.current.access.canBypass).toBe(true);
  expect(result.current.account.error).toMatchObject({
    kind: "http",
    status: 500,
  });

  // When
  mockFetch.mockImplementation(async (url) =>
    String(url).endsWith("/accounts/me")
      ? new Response(null, { status: 403 })
      : Response.json(full),
  );
  await act(async () => {
    await result.current.access.retry();
  });

  // Then
  await waitFor(() => expect(result.current.access.operations).toBe(false));
  expect(result.current.access.canBypass).toBe(false);

  // When
  mockFetch.mockImplementation(async (url) => {
    if (String(url).endsWith("/accounts/me")) {
      throw new Error("Current account network failure");
    }
    return Response.json(full);
  });
  await act(async () => {
    void result.current.access.retry();
    await jest.advanceTimersByTimeAsync(8_000);
  });

  // Then
  expect(result.current.account.error).toMatchObject({ kind: "network" });
  expect(result.current.access.operations).toBe(false);
  expect(result.current.access.canBypass).toBe(false);
});

it("requires explicit choice for binary requests while independent identification remains unchanged", async () => {
  // Given
  const { result } = await renderAccessHooks();
  await waitFor(() => expect(result.current.access.canBypass).toBe(true));
  const options = {
    headers: { Authorization: "Bearer existing" },
  };
  await getAccountPhoto(
    account.accountId,
    result.current.ordinary.request(options),
  );
  expect(
    new Headers(mockFetch.mock.lastCall?.[1]?.headers).has(
      "Blockout-Maintenance-Bypass",
    ),
  ).toBe(false);

  // When
  await act(() => {
    result.current.access.bypassMaintenance();
  });
  await getAccountPhoto(
    account.accountId,
    result.current.ordinary.request(options),
  );

  // Then
  expect(
    new Headers(mockFetch.mock.lastCall?.[1]?.headers).get(
      "Blockout-Maintenance-Bypass",
    ),
  ).toBe("true");
  expect(
    new Headers(mockFetch.mock.lastCall?.[1]?.headers).get("Authorization"),
  ).toBe("Bearer existing");
  await getMyAccount(options);
  expect(
    new Headers(mockFetch.mock.lastCall?.[1]?.headers).has(
      "Blockout-Maintenance-Bypass",
    ),
  ).toBe(false);
});

it("blocks an existing maintenance bypass when the app falls below the new minimum version", async () => {
  // Given
  const { result } = await renderAccessHooks();
  await waitFor(() => expect(result.current.access.canBypass).toBe(true));
  await act(() => {
    result.current.access.bypassMaintenance();
  });
  expect(result.current.access.ordinary).toBe(true);

  // When
  full.versions.ios = {
    minimumVersion: "9999.0.0",
    storeUrl: "https://apps.apple.com/app/id123",
  };
  await act(async () => {
    await result.current.access.retry();
  });

  // Then
  await waitFor(() => expect(result.current.access.ordinary).toBe(false));
  expect(result.current.access.gate).toBe("maintenance");
  expect(result.current.access.canBypass).toBe(false);
  expect(result.current.ordinary.admitted).toBe(false);
});

it("clears personal choice only after a successful complete inactive check", async () => {
  // Given
  const { result } = await renderAccessHooks();
  await waitFor(() => expect(result.current.access.canBypass).toBe(true));
  await act(() => {
    result.current.access.bypassMaintenance();
  });
  full = {
    ...full,
    maintenance: { active: false, message: null, imageUrl: null },
  };

  // When
  await act(async () => {
    await result.current.access.retry();
  });

  // Then
  await waitFor(() => expect(result.current.ordinary.bypass).toBeUndefined());
});

it("does not send the first operator's bypass when explicit sign-in establishes another principal", async () => {
  // Given
  const { result } = await renderAccessHooks();
  await waitFor(() => expect(result.current.access.canBypass).toBe(true));
  await act(() => {
    result.current.access.bypassMaintenance();
  });
  expect(result.current.access.ordinary).toBe(true);
  const credentials = {
    ...credentialsFor("auth0|operator181"),
    accessToken: "second-operator",
  };
  mockAuth0.webAuth.mockResolvedValueOnce(credentials);
  mockAuth0.getCredentials.mockResolvedValue(credentials);
  mockFetch.mockImplementation(async (url, options) => {
    if (options?.method === "POST") {
      return new Response(null, { status: 503 });
    }
    return Response.json(
      String(url).endsWith("/application-access")
        ? full
        : { ...account, accountId: "00000000-0000-4000-8000-000000000181" },
    );
  });

  // When
  const { connection, signIn } = result.current.session;
  await act(async () => {
    await expect(
      connection.mutateAsync({
        audience: "https://api.example.invalid",
        signIn,
      }),
    ).rejects.toMatchObject({ kind: "http", status: 503 });
  });

  // Then
  const post = mockFetch.mock.calls.find(
    ([url, options]) =>
      String(url).endsWith("/accounts") && options?.method === "POST",
  );
  const headers = new Headers(post?.[1]?.headers);
  expect(headers.get("Authorization")).toBe("Bearer second-operator");
  expect(headers.has("Blockout-Maintenance-Bypass")).toBe(false);
  expect(result.current.access.ordinary).toBe(false);
});

it("keeps the new operator's choice when the previous operator's save is refused late", async () => {
  // Given
  const { result } = await renderAccessHooks();
  await waitFor(() => expect(result.current.access.canBypass).toBe(true));
  await act(() => {
    result.current.access.bypassMaintenance();
  });
  const response = Promise.withResolvers<Response>();
  mockFetch.mockReturnValueOnce(response.promise);
  const save = result.current.profileSave.mutateAsync({
    metadata: { username: "Updated" },
  });
  await waitFor(() =>
    expect(mockFetch).toHaveBeenCalledWith(
      expect.stringContaining(account.accountId),
      expect.objectContaining({ method: "PATCH" }),
    ),
  );
  const next = {
    ...account,
    accountId: "00000000-0000-4000-8000-000000000181",
  };
  const credentials = credentialsFor("auth0|operator181");
  mockAuth0.webAuth.mockResolvedValueOnce(credentials);
  mockAuth0.getCredentials.mockResolvedValue(credentials);
  mockFetch.mockResolvedValueOnce(Response.json(next));
  await act(async () => {
    await result.current.session.signIn("https://api.example.invalid");
  });
  await waitFor(() =>
    expect(result.current.session.accountId).toBe(next.accountId),
  );
  expect(result.current.access.ordinary).toBe(false);
  await act(() => {
    result.current.access.bypassMaintenance();
  });
  expect(result.current.access.ordinary).toBe(true);

  // When
  full.maintenance.message = "Updated maintenance";
  await act(async () => {
    response.resolve(new Response(null, { status: 403 }));
    await expect(save).rejects.toMatchObject({ kind: "http", status: 403 });
  });

  // Then
  await waitFor(() =>
    expect(result.current.access.query.data?.maintenance.message).toBe(
      "Updated maintenance",
    ),
  );
  expect(result.current.access.ordinary).toBe(true);
  expect(result.current.ordinary.bypass?.accountId).toBe(next.accountId);
});

it.each([401, 403])(
  "clears current personal intent after its HTTP %i refusal",
  async (status) => {
    // Given
    const { result } = await renderAccessHooks();
    await waitFor(() => expect(result.current.access.canBypass).toBe(true));
    await act(() => {
      result.current.access.bypassMaintenance();
    });
    const options = result.current.ordinary.request({
      headers: { Authorization: "Bearer existing" },
    });
    mockFetch.mockResolvedValueOnce(new Response(null, { status }));

    // When
    await act(async () => {
      await expect(
        getAccountPhoto(account.accountId, options),
      ).rejects.toMatchObject({ kind: "http", status });
    });

    // Then
    expect(result.current.ordinary.bypass).toBeUndefined();
    expect(result.current.access.query.data?.maintenance.active).toBe(true);
  },
);
