import { QueryClientProvider, useQueryClient } from "@tanstack/react-query";
import {
  act,
  cleanup,
  render,
  renderHook,
  screen,
  waitFor,
} from "@testing-library/react-native";
import { AppState, Text, type AppStateStatus } from "react-native";
import { CredentialsManagerErrorCodes } from "react-native-auth0";
import {
  changeAccountProfile,
  getGetAccountPhotoQueryKey,
  getGetMyAccountQueryKey,
} from "../../../../.generated/mobile";
import { initializeV2Installation } from "@/features/onboarding/initialize-v2-installation";
import { ApplicationAccessProvider } from "@/features/access/queries/use-application-access";
import { applicationAccessResponse as mockApplicationAccessResponse } from "@/shared/api/test-support/application-access";
import { createQueryClient } from "@/shared/query/query-client";
import {
  AccountSessionProvider,
  useAccountSession,
  type AccountSessionProviderProps,
} from "../session/account-session-provider";
import { useCurrentAccount } from "../api/use-current-account";
import { isAccountMissing } from "../api/current-account-query";
import { useAccountAvailability } from "../current-account";
import { accountResponse } from "../test-support/account-response";
import { credentialsFor, mockAuth0 } from "../test-support/native-auth0";

jest.mock("@/features/onboarding/initialize-v2-installation", () => ({
  initializeV2Installation: jest.fn(),
}));
jest.mock("react-native-auth0", () => {
  jest.requireActual("react-native").NativeModules.A0Auth0 = jest.requireActual(
    "../test-support/native-auth0",
  ).mockAuth0;
  return jest.requireActual("react-native-auth0");
});
jest.mock("expo/fetch", () => ({
  fetch: (url: RequestInfo | URL, options?: RequestInit) =>
    String(url).endsWith("/application-access")
      ? Promise.resolve(Response.json(mockApplicationAccessResponse()))
      : mockFetch(url, options),
}));
const mockFetch = jest.fn<
  Promise<Response>,
  [RequestInfo | URL, RequestInit?]
>();
const env = { ...process.env };
const account = accountResponse();
let publicClient = createQueryClient();

/** Actual public Query/F12 and private SDK providers; public access HTTP stays separate from account-request assertions. */
function SessionProviders({
  children,
  ...props
}: Readonly<AccountSessionProviderProps>) {
  return (
    <QueryClientProvider client={publicClient}>
      <ApplicationAccessProvider>
        <AccountSessionProvider {...props}>{children}</AccountSessionProvider>
      </ApplicationAccessProvider>
    </QueryClientProvider>
  );
}

beforeEach(() => {
  jest.useFakeTimers();
  publicClient = createQueryClient();
  Object.assign(process.env, {
    EXPO_PUBLIC_API_URL: "https://api.example.invalid",
    EXPO_PUBLIC_AUTH0_DOMAIN: "identity.example.invalid",
    EXPO_PUBLIC_AUTH0_CLIENT_ID: "mobile-test",
  });
  jest.mocked(initializeV2Installation).mockReset().mockResolvedValue();
  mockAuth0.hasValidCredentials.mockReset().mockResolvedValue(true);
  mockAuth0.getCredentials
    .mockReset()
    .mockResolvedValue(credentialsFor("auth0|a"));
  mockAuth0.webAuth.mockReset().mockResolvedValue(credentialsFor("auth0|b"));
  mockAuth0.webAuthLogout.mockReset().mockResolvedValue();
  mockAuth0.saveCredentials.mockReset().mockResolvedValue();
  mockAuth0.clearCredentials.mockReset().mockResolvedValue();
  mockFetch.mockReset().mockImplementation(async () => Response.json(account));
});
afterEach(async () => {
  await cleanup();
  publicClient.clear();
  // Await pending Query batches before restoring the test's real timer environment.
  await act(async () => jest.runOnlyPendingTimersAsync());
  jest.useRealTimers();
  process.env = { ...env };
  jest.restoreAllMocks();
});

/** Reads derived availability through the real native/Query owners; only SDK I/O and HTTPS are controlled. */
function useIdentity() {
  return useAccountAvailability();
}

/** Additional mounted screens observe the real shared read without starting another account lifetime. */
function AccountObserver({ label }: Readonly<{ label: string }>) {
  const { account } = useIdentity();
  return (
    <Text>{`${label}: ${account.status} / ${account.data?.username ?? "none"}`}</Text>
  );
}

it("keeps consumers behind F14 initialization before restoring native identity", async () => {
  // Given
  const initialization = Promise.withResolvers<void>();
  jest
    .mocked(initializeV2Installation)
    .mockReturnValueOnce(initialization.promise);

  // When
  await render(
    <SessionProviders fallback={<Text>Preparing installation</Text>}>
      <Text>Application</Text>
    </SessionProviders>,
  );

  // Then
  expect(screen.getByText("Preparing installation")).toBeOnTheScreen();
  expect(screen.queryByText("Application")).not.toBeOnTheScreen();
  expect(mockAuth0.hasValidCredentials).not.toHaveBeenCalled();

  // When
  await act(async () => initialization.resolve());

  // Then
  expect(await screen.findByText("Application")).toBeOnTheScreen();
  expect(mockAuth0.hasValidCredentials).toHaveBeenCalled();
});

it("restores through Auth0 and derives the business UUID from the native account query", async () => {
  // Given: Auth0 restoration and the current-account response are available.

  // When
  const hook = await renderHook(useIdentity, {
    wrapper: SessionProviders,
  });

  // Then
  await waitFor(() =>
    expect(hook.result.current.account.data).toEqual(account),
  );
  expect(hook.result.current.session.subject).toBe("auth0|a");
  expect(hook.result.current.session.accountId).toBe(account.accountId);
  expect(hook.result.current.session.status).toBe("authenticated");
  expect(hook.result.current.usable).toBe(true);
  expect(hook.result.current.refusal).toBeUndefined();
  expect(
    mockFetch.mock.calls.every(([, options]) => options?.method !== "POST"),
  ).toBe(true);
  expect(mockAuth0.webAuth).not.toHaveBeenCalled();
});

it.each(["success", "error", "pending"] as const)(
  "reuses a shared %s account read when another screen observer mounts",
  async (outcome) => {
    // Given
    const response = Promise.withResolvers<Response>();
    mockFetch.mockReturnValue(response.promise);
    const view = await render(
      <SessionProviders>
        <AccountObserver label="First" />
      </SessionProviders>,
    );
    await waitFor(() => expect(mockFetch).toHaveBeenCalledTimes(1));
    if (outcome !== "pending") {
      await act(async () =>
        response.resolve(
          outcome === "success"
            ? Response.json(account)
            : new Response(null, { status: 401 }),
        ),
      );
    }
    const expected = `${outcome} / ${outcome === "success" ? account.username : "none"}`;
    await screen.findByText(`First: ${expected}`);

    try {
      // When
      await view.rerender(
        <SessionProviders>
          <AccountObserver label="First" />
          <AccountObserver label="Second" />
        </SessionProviders>,
      );

      // Then
      expect(await screen.findByText(`Second: ${expected}`)).toBeOnTheScreen();
      expect(mockFetch).toHaveBeenCalledTimes(1);
      expect(mockAuth0.webAuth).not.toHaveBeenCalled();
    } finally {
      await act(async () => response.resolve(Response.json(account)));
    }
  },
);

it.each(["typed", "ambiguous"] as const)(
  "keeps an initially absent account unusable and distinguishes %s 404 recovery",
  async (absence) => {
    // Given
    mockFetch.mockResolvedValue(
      absence === "typed"
        ? Response.json(
            {
              type: "urn:blockout:problem:not-found",
              title: "Not found",
              status: 404,
            },
            {
              status: 404,
              headers: { "Content-Type": "application/problem+json" },
            },
          )
        : new Response(null, { status: 404 }),
    );

    // When
    const hook = await renderHook(useIdentity, {
      wrapper: SessionProviders,
    });

    // Then
    await waitFor(() =>
      expect(hook.result.current.account.error).toMatchObject({ status: 404 }),
    );
    expect(hook.result.current.account.data).toBeNull();
    expect(hook.result.current.usable).toBe(false);
    expect(hook.result.current.session.status).toBe("authenticated");
    expect(isAccountMissing(hook.result.current.account.error)).toBe(
      absence === "typed",
    );
    expect(mockFetch).toHaveBeenCalledTimes(1);
    expect(mockAuth0.webAuth).not.toHaveBeenCalled();
  },
);

it("withdraws a known account after native nonrenewable credentials without treating it as an HTTP refusal", async () => {
  // Given
  const hook = await renderHook(useIdentity, {
    wrapper: SessionProviders,
  });
  await waitFor(() =>
    expect(hook.result.current.account.data).toEqual(account),
  );
  mockAuth0.getCredentials.mockRejectedValueOnce({
    code: CredentialsManagerErrorCodes.NO_REFRESH_TOKEN,
    message: "Credentials unavailable",
  });

  // When
  await act(async () => {
    await hook.result.current.account.refetch();
  });

  // Then
  await waitFor(() =>
    expect(hook.result.current.session.status).toBe(
      "reauthentication-required",
    ),
  );
  expect(hook.result.current.account.data).toBeNull();
  expect(hook.result.current.session.accountId).toBeNull();
  expect(hook.result.current.usable).toBe(false);
  expect(hook.result.current.refusal).toBeUndefined();
  expect(mockFetch).toHaveBeenCalledTimes(1);
  expect(mockAuth0.webAuth).not.toHaveBeenCalled();
});

it.each([
  { code: CredentialsManagerErrorCodes.NO_REFRESH_TOKEN, withdrawn: true },
  { code: CredentialsManagerErrorCodes.NO_NETWORK, withdrawn: false },
])(
  "withdraws the profile and stops its pending read only on nonrenewable credentials ($code)",
  async ({ code, withdrawn }) => {
    // Given
    const profile = accountResponse({ hasPhoto: true });
    mockFetch.mockResolvedValueOnce(Response.json(profile));
    const hook = await renderHook(
      () => ({ ...useIdentity(), client: useQueryClient() }),
      { wrapper: SessionProviders },
    );
    await waitFor(() => expect(hook.result.current.usable).toBe(true));
    const photoKey = getGetAccountPhotoQueryKey(profile.accountId);
    const photo = "data:image/png;base64,photo";
    hook.result.current.client.setQueryData(photoKey, photo);
    const response = Promise.withResolvers<Response>();
    mockFetch.mockReturnValueOnce(response.promise);
    let pending: Promise<unknown> | undefined;
    await act(async () => {
      pending = hook.result.current.account.refetch();
    });
    await waitFor(() => expect(mockFetch).toHaveBeenCalledTimes(2));
    mockAuth0.getCredentials.mockRejectedValueOnce({
      code,
      message: "Credentials unavailable",
    });
    const latest = { ...profile, username: "Updated" };

    try {
      // When
      await act(async () => {
        await expect(
          hook.result.current.session.getCredentials(),
        ).rejects.toMatchObject({ code });
      });

      // Then
      await waitFor(() =>
        expect(hook.result.current.session.accountId).toBe(
          withdrawn ? null : profile.accountId,
        ),
      );
      expect(hook.result.current.session.status).toBe(
        withdrawn ? "reauthentication-required" : "authenticated",
      );
      expect(hook.result.current.client.getQueryData(photoKey)).toBe(
        withdrawn ? null : photo,
      );
      expect(mockFetch.mock.calls[1]?.[1]?.signal?.aborted).toBe(withdrawn);
    } finally {
      // When
      await act(async () => {
        response.resolve(Response.json(latest));
        await pending;
      });
    }

    // Then
    await waitFor(() =>
      expect(hook.result.current.account.data).toEqual(
        withdrawn ? null : latest,
      ),
    );
    expect(hook.result.current.usable).toBe(!withdrawn);
    expect(hook.result.current.refusal).toBeUndefined();
    expect(mockAuth0.webAuth).not.toHaveBeenCalled();
  },
);

it.each(["offline", "success"])(
  "keeps the reconnection requirement after a concurrent credential request returns %s",
  async (outcome) => {
    // Given
    const hook = await renderHook(useIdentity, { wrapper: SessionProviders });
    await waitFor(() => expect(hook.result.current.usable).toBe(true));
    const earlier = Promise.withResolvers<ReturnType<typeof credentialsFor>>();
    const revoked = CredentialsManagerErrorCodes.NO_REFRESH_TOKEN;
    const offline = CredentialsManagerErrorCodes.NO_NETWORK;
    mockAuth0.getCredentials
      .mockReturnValueOnce(earlier.promise)
      .mockRejectedValueOnce({ code: revoked, message: "Expired" });
    const pending = hook.result.current.session.getCredentials();
    await act(async () => {
      await expect(
        hook.result.current.session.getCredentials(),
      ).rejects.toMatchObject({ code: revoked });
    });

    // When
    await act(async () => {
      if (outcome === "offline") {
        earlier.reject({ code: offline, message: "Offline" });
        await expect(pending).rejects.toMatchObject({ code: offline });
      } else {
        earlier.resolve(credentialsFor("auth0|a"));
        await pending;
      }
    });

    // Then
    expect(hook.result.current.session.status).toBe(
      "reauthentication-required",
    );
    expect(hook.result.current.session.accountId).toBeNull();
    expect(mockFetch).toHaveBeenCalledTimes(1);
  },
);

it("keeps the previous account unavailable until a fresh read after reconnecting the same principal", async () => {
  // Given
  const hook = await renderHook(useIdentity, { wrapper: SessionProviders });
  await waitFor(() => expect(hook.result.current.usable).toBe(true));
  const code = CredentialsManagerErrorCodes.NO_REFRESH_TOKEN;
  const staleSuccess =
    Promise.withResolvers<ReturnType<typeof credentialsFor>>();
  const staleFailure =
    Promise.withResolvers<ReturnType<typeof credentialsFor>>();
  mockAuth0.getCredentials
    .mockReturnValueOnce(staleSuccess.promise)
    .mockReturnValueOnce(staleFailure.promise)
    .mockRejectedValueOnce({ code, message: "Expired" });
  const success = hook.result.current.session.getCredentials();
  const failure = hook.result.current.session.getCredentials();
  await act(async () => {
    await expect(
      hook.result.current.session.getCredentials(),
    ).rejects.toMatchObject({ code });
  });
  expect(hook.result.current.session.status).toBe("reauthentication-required");
  mockAuth0.webAuth.mockResolvedValue(credentialsFor("auth0|a"));
  const read = Promise.withResolvers<Response>();
  mockFetch.mockImplementation(async (_url, request) =>
    request?.method === "POST"
      ? new Response(null, { status: 503 })
      : read.promise,
  );
  try {
    // When
    await act(async () => {
      const { connection, signIn } = hook.result.current.session;
      await expect(
        connection.mutateAsync({
          audience: "https://api.example.invalid",
          signIn,
        }),
      ).rejects.toMatchObject({ status: 503 });
    });

    // Then
    await waitFor(() =>
      expect(hook.result.current.session.status).toBe("authenticated"),
    );
    expect(hook.result.current.session.subject).toBe("auth0|a");
    expect(hook.result.current.usable).toBe(false);
    expect(hook.result.current.session.accountId).toBeNull();
    await waitFor(() =>
      expect(hook.result.current.account.isFetching).toBe(true),
    );

    // When
    const refreshed = accountResponse({
      accountId: "00000000-0000-4000-8000-000000000002",
      username: "Refreshed",
    });
    await act(() => read.resolve(Response.json(refreshed)));

    // Then
    await waitFor(() => expect(hook.result.current.usable).toBe(true));
    expect(hook.result.current.account.data).toEqual(refreshed);

    // When: both outcomes from before the login arrive under the same subject.
    await act(async () => {
      staleSuccess.resolve(credentialsFor("auth0|a"));
      staleFailure.reject({ code, message: "Expired" });
      await expect(success).rejects.toMatchObject({ kind: "cancelled" });
      await expect(failure).rejects.toMatchObject({ kind: "cancelled" });
    });

    // Then
    expect(hook.result.current.session.status).toBe("authenticated");
    expect(hook.result.current.account.data).toEqual(refreshed);
    expect(mockFetch.mock.calls.map(([, request]) => request?.method)).toEqual([
      "GET",
      "POST",
      "GET",
    ]);
  } finally {
    await act(() => read.resolve(Response.json(account)));
  }
});

it("keeps accepted account data when a cancelled read later returns another UUID", async () => {
  // Given
  const hook = await renderHook(
    () => ({ ...useIdentity(), client: useQueryClient() }),
    { wrapper: SessionProviders },
  );
  await waitFor(() =>
    expect(hook.result.current.account.data).toEqual(account),
  );
  const response = Promise.withResolvers<Response>();
  mockFetch.mockReturnValueOnce(response.promise);
  let pending: Promise<unknown> | undefined;
  await act(async () => {
    pending = hook.result.current.account.refetch();
  });
  await waitFor(() => expect(mockFetch).toHaveBeenCalledTimes(2));

  // When
  await act(async () => {
    await hook.result.current.client.cancelQueries({
      queryKey: getGetMyAccountQueryKey(),
      exact: true,
    });
    await pending;
    response.resolve(
      Response.json(
        accountResponse({ accountId: "00000000-0000-4000-8000-000000000002" }),
      ),
    );
  });

  // Then
  expect(mockFetch.mock.calls[1]?.[1]?.signal?.aborted).toBe(true);
  expect(hook.result.current.account.data).toEqual(account);
  expect(hook.result.current.session.accountId).toBe(account.accountId);
  expect(hook.result.current.usable).toBe(true);
  expect(hook.result.current.account.error).toBeNull();
});

it.each([401, 403, 404])(
  "keeps an account withdrawn after HTTP %i and a later technical failure until a successful read",
  async (status) => {
    // Given
    const hook = await renderHook(
      () => {
        useQueryClient().setQueryDefaults([], { retry: false });
        return useIdentity();
      },
      { wrapper: SessionProviders },
    );
    await waitFor(() =>
      expect(hook.result.current.account.data).toEqual(account),
    );
    mockFetch.mockResolvedValue(new Response(null, { status }));
    await act(async () => {
      await hook.result.current.account.refetch();
    });
    await waitFor(() =>
      expect(hook.result.current.account.error).toMatchObject({ status }),
    );
    expect(hook.result.current.account.data).toBeNull();
    expect(hook.result.current.usable).toBe(false);
    expect(hook.result.current.refusal).toMatchObject({ status });

    // When
    mockFetch.mockResolvedValue(new Response(null, { status: 503 }));
    let latestError: unknown;
    await act(async () => {
      latestError = (await hook.result.current.account.refetch()).error;
    });

    // Then
    expect(latestError).toMatchObject({ status: 503 });
    await waitFor(() =>
      expect(hook.result.current.account.error).toMatchObject({ status: 503 }),
    );
    expect(hook.result.current.account.data).toBeNull();
    expect(hook.result.current.session.accountId).toBeNull();
    expect(hook.result.current.session.status).toBe("authenticated");
    expect(hook.result.current.usable).toBe(false);
    expect(hook.result.current.refusal).toBeUndefined();
    expect(
      mockFetch.mock.calls.every(([, options]) => options?.method !== "POST"),
    ).toBe(true);
    expect(mockAuth0.webAuth).not.toHaveBeenCalled();

    // When: the same principal resolves a new business account through an ordinary successful read.
    const replacement = accountResponse({
      accountId: "00000000-0000-4000-8000-000000000002",
      username: "Replacement",
    });
    mockFetch.mockResolvedValue(Response.json(replacement));
    await act(async () => {
      await hook.result.current.account.refetch();
    });

    // Then
    await waitFor(() =>
      expect(hook.result.current.session.accountId).toBe(replacement.accountId),
    );
    expect(hook.result.current.account.data).toEqual(replacement);
    expect(hook.result.current.account.error).toBeNull();
    expect(hook.result.current.session.subject).toBe("auth0|a");
    expect(hook.result.current.usable).toBe(true);
    expect(hook.result.current.refusal).toBeUndefined();
    expect(mockAuth0.webAuth).not.toHaveBeenCalled();
    expect(
      mockFetch.mock.calls.every(([, options]) => options?.method !== "POST"),
    ).toBe(true);
  },
);

it("retains a known matching account after a technical reread failure", async () => {
  // Given
  const hook = await renderHook(
    () => {
      useQueryClient().setQueryDefaults([], { retry: false });
      return useIdentity();
    },
    { wrapper: SessionProviders },
  );
  await waitFor(() =>
    expect(hook.result.current.account.data).toEqual(account),
  );

  // When
  mockFetch.mockResolvedValue(new Response(null, { status: 503 }));
  await act(async () => {
    await hook.result.current.account.refetch();
  });

  // Then
  await waitFor(() =>
    expect(hook.result.current.account.error).toMatchObject({ status: 503 }),
  );
  expect(hook.result.current.account.data).toEqual(account);
  expect(hook.result.current.session.accountId).toBe(account.accountId);
  expect(hook.result.current.session.status).toBe("authenticated");
  expect(hook.result.current.usable).toBe(true);
  expect(hook.result.current.refusal).toBeUndefined();
});

it("distinguishes a never-loaded account from known data during initial failure", async () => {
  // Given
  const response = Promise.withResolvers<Response>();
  mockFetch.mockReturnValue(response.promise);
  const hook = await renderHook(
    () => {
      useQueryClient().setQueryDefaults([], { retry: false });
      return useIdentity();
    },
    { wrapper: SessionProviders },
  );
  await waitFor(() => expect(hook.result.current.account.isLoading).toBe(true));
  expect(hook.result.current.usable).toBe(false);

  // When
  await act(async () => response.resolve(new Response(null, { status: 503 })));

  // Then
  await waitFor(() =>
    expect(hook.result.current.account.error).toMatchObject({ status: 503 }),
  );
  expect(hook.result.current.session.status).toBe("authenticated");
  expect(hook.result.current.session.accountId).toBeNull();
  expect(hook.result.current.usable).toBe(false);
  expect(hook.result.current.refusal).toBeUndefined();
  expect(mockAuth0.webAuth).not.toHaveBeenCalled();
});

it("keeps a cancelled credential handoff distinct from the preceding account absence", async () => {
  // Given
  mockFetch.mockResolvedValue(new Response(null, { status: 404 }));
  const hook = await renderHook(
    () => {
      useQueryClient().setQueryDefaults([], { retry: false });
      return useIdentity();
    },
    { wrapper: SessionProviders },
  );
  await waitFor(() =>
    expect(hook.result.current.account.error).toMatchObject({ status: 404 }),
  );
  const previousRequests = mockFetch.mock.calls.length;

  // When
  mockAuth0.getCredentials.mockResolvedValue(credentialsFor("auth0|b"));
  await act(async () => {
    await hook.result.current.account.refetch();
  });

  // Then
  await waitFor(() =>
    expect(hook.result.current.account.error).toMatchObject({
      kind: "cancelled",
    }),
  );
  expect(hook.result.current.usable).toBe(false);
  expect(hook.result.current.refusal).toBeUndefined();
  expect(hook.result.current.session.status).toBe("authenticated");
  expect(mockFetch).toHaveBeenCalledTimes(previousRequests);
  expect(mockAuth0.webAuth).not.toHaveBeenCalled();
});

it("reads once on restoration, foreground, explicit refresh and invalidation, then removes its native subscription", async () => {
  // Given: the actual account observers share Query; only the native AppState event is controlled.
  const listeners = new Set<(state: AppStateStatus) => void>();
  jest.spyOn(AppState, "addEventListener").mockImplementation((_, listener) => {
    listeners.add(listener);
    return { remove: () => listeners.delete(listener) };
  });
  const hook = await renderHook(
    () => ({
      ...useIdentity(),
      secondAccount: useCurrentAccount(),
      client: useQueryClient(),
    }),
    { wrapper: SessionProviders },
  );
  await waitFor(() =>
    expect(hook.result.current.account.data).toEqual(account),
  );
  expect(mockFetch).toHaveBeenCalledTimes(1);
  const response = Promise.withResolvers<Response>();
  mockFetch.mockReturnValue(response.promise);

  // When: repeated native active events share the already pending read.
  await act(async () => {
    listeners.forEach((listener) => listener("active"));
    listeners.forEach((listener) => listener("active"));
  });

  // Then
  expect(mockFetch).toHaveBeenCalledTimes(2);

  // When
  const replacement = accountResponse({
    accountId: "00000000-0000-4000-8000-000000000002",
    username: "Replacement",
  });
  await act(async () => response.resolve(Response.json(replacement)));

  // Then
  await waitFor(() =>
    expect(hook.result.current.session.accountId).toBe(replacement.accountId),
  );
  expect(hook.result.current.secondAccount.data).toEqual(replacement);

  // When: a successful explicit refresh is followed by relevant invalidation.
  mockFetch.mockImplementation(async () => Response.json(replacement));
  await act(async () => {
    await hook.result.current.account.refetch();
  });

  // Then
  expect(mockFetch).toHaveBeenCalledTimes(3);

  // When
  await act(async () => {
    await hook.result.current.client.invalidateQueries({
      queryKey: getGetMyAccountQueryKey(),
      exact: true,
    });
  });

  // Then
  expect(mockFetch).toHaveBeenCalledTimes(4);
  expect(hook.result.current.account.data).toEqual(replacement);
  expect(hook.result.current.secondAccount.data).toEqual(replacement);

  // When
  await act(async () =>
    listeners.forEach((listener) => listener("background")),
  );
  await hook.unmount();

  // Then
  expect(mockFetch).toHaveBeenCalledTimes(4);
  expect(listeners.size).toBe(0);
  expect(mockAuth0.webAuth).not.toHaveBeenCalled();
});

it("does not read a guest account on foreground return", async () => {
  // Given
  mockAuth0.hasValidCredentials.mockResolvedValue(false);
  const listeners = new Set<(state: AppStateStatus) => void>();
  jest.spyOn(AppState, "addEventListener").mockImplementation((_, listener) => {
    listeners.add(listener);
    return { remove: () => listeners.delete(listener) };
  });
  const hook = await renderHook(useIdentity, {
    wrapper: SessionProviders,
  });
  await waitFor(() => expect(hook.result.current.session.status).toBe("guest"));

  // When
  await act(async () => listeners.forEach((listener) => listener("active")));

  // Then
  expect(hook.result.current.usable).toBe(false);
  expect(mockFetch).not.toHaveBeenCalled();
  expect(mockAuth0.webAuth).not.toHaveBeenCalled();
});

it("retains guest navigation after initialization failure and retries explicitly", async () => {
  // Given
  jest
    .mocked(initializeV2Installation)
    .mockRejectedValueOnce(new Error("Storage unavailable"));
  const hook = await renderHook(useAccountSession, {
    wrapper: SessionProviders,
  });
  await waitFor(() =>
    expect(hook.result.current.status).toBe("initialization-error"),
  );
  expect(mockFetch).not.toHaveBeenCalled();

  // When
  await act(() => hook.result.current.retryInitialization());

  // Then
  await waitFor(() => expect(hook.result.current.status).toBe("authenticated"));
  expect(mockAuth0.clearCredentials).not.toHaveBeenCalled();
});

it("does not dispatch an original account command with a different principal's credentials", async () => {
  // Given
  const hook = await renderHook(useIdentity, {
    wrapper: SessionProviders,
  });
  await waitFor(() =>
    expect(hook.result.current.session.accountId).toBe(account.accountId),
  );
  const original = hook.result.current.session;
  mockAuth0.getCredentials.mockResolvedValue(credentialsFor("auth0|b"));

  // When
  await act(async () => {
    const write = original
      .getCredentials()
      .then((credentials) =>
        changeAccountProfile(
          account.accountId,
          { metadata: { username: "Alice" } },
          { headers: { Authorization: `Bearer ${credentials.accessToken}` } },
        ),
      );
    await expect(write).rejects.toMatchObject({ kind: "cancelled" });
  });

  // Then
  expect(
    mockFetch.mock.calls.some(([, options]) => options?.method === "PATCH"),
  ).toBe(false);
});

it("returns the SDK's explicit login principal without establishing on restoration", async () => {
  // Given
  mockAuth0.hasValidCredentials.mockResolvedValue(false);
  const hook = await renderHook(useAccountSession, {
    wrapper: SessionProviders,
  });
  expect(hook.result.current.status).toBe("guest");
  mockAuth0.getCredentials.mockResolvedValue(credentialsFor("auth0|b"));

  // When
  let login: Awaited<ReturnType<typeof hook.result.current.signIn>>;
  await act(async () => {
    login = await hook.result.current.signIn("https://api.example.invalid");
  });

  // Then
  expect(login?.subject).toBe("auth0|b");
  await expect(login?.getCredentials()).resolves.toEqual(
    credentialsFor("auth0|b"),
  );
  expect(mockAuth0.webAuth).toHaveBeenCalledTimes(1);
  expect(
    mockFetch.mock.calls.some(([, options]) => options?.method === "POST"),
  ).toBe(false);
});

it("rejects A's pending credential read after B has signed in", async () => {
  // Given
  const credentialsA = { ...credentialsFor("auth0|a"), accessToken: "token-a" };
  const credentialsB = { ...credentialsFor("auth0|b"), accessToken: "token-b" };
  const accountB = accountResponse({
    accountId: "00000000-0000-4000-8000-000000000002",
    username: "Bob",
  });
  mockAuth0.getCredentials.mockResolvedValue(credentialsA);
  mockAuth0.webAuth.mockResolvedValue(credentialsB);
  mockFetch.mockImplementation(async (_url, options) =>
    Response.json(
      new Headers(options?.headers).get("Authorization") === "Bearer token-b"
        ? accountB
        : account,
    ),
  );
  const hook = await renderHook(
    () => ({ ...useIdentity(), client: useQueryClient() }),
    { wrapper: SessionProviders },
  );
  await waitFor(() =>
    expect(hook.result.current.session.accountId).toBe(account.accountId),
  );
  const original = hook.result.current.session;
  const delayed = Promise.withResolvers<typeof credentialsA>();
  mockAuth0.getCredentials
    .mockReturnValueOnce(delayed.promise)
    .mockResolvedValue(credentialsB);
  const oldRead = original.getCredentials();
  await act(async () => {
    await hook.result.current.session.signIn("https://api.example.invalid");
  });
  await waitFor(() =>
    expect(hook.result.current.session.accountId).toBe(accountB.accountId),
  );
  const currentClient = hook.result.current.client;
  // Freeze any unintended new restoration so a transient wrong native identity cannot hide itself.
  const nextCredentials = Promise.withResolvers<typeof credentialsB>();
  mockAuth0.getCredentials.mockReturnValue(nextCredentials.promise);
  try {
    // When
    await act(async () => {
      const cancellation = expect(oldRead).rejects.toMatchObject({
        kind: "cancelled",
      });
      delayed.resolve(credentialsA);
      await cancellation;
    });

    // Then
    expect(hook.result.current.session.subject).toBe("auth0|b");
    expect(hook.result.current.session.accountId).toBe(accountB.accountId);
    expect(hook.result.current.client).toBe(currentClient);
    expect(hook.result.current.account.data).toEqual(accountB);
  } finally {
    await act(async () => nextCredentials.resolve(credentialsB));
  }
});
