import type { PropsWithChildren } from "react";
import { QueryClientProvider, useQueryClient } from "@tanstack/react-query";
import {
  act,
  cleanup,
  renderHook,
  waitFor,
} from "@testing-library/react-native";
import { getGetMyAccountQueryKey } from "../../../../.generated/mobile";
import { ApplicationAccessProvider } from "@/features/access/queries/use-application-access";
import { AccountSessionProvider } from "@/features/accounts/session/account-session-provider";
import { accountResponse } from "@/features/accounts/test-support/account-response";
import {
  credentialsFor,
  mockAuth0,
} from "@/features/accounts/test-support/native-auth0";
import { applicationAccessResponse } from "@/shared/api/test-support/application-access";
import { createQueryClient } from "@/shared/query/query-client";
import {
  useAnnouncementActions,
  useAnnouncementDraft,
  useAnnouncementOverview,
  useEditableAnnouncement,
  useOperatorImage,
  useRemoveAnnouncement,
} from "../api/administration";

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
  fetch: (url: string, init: RequestInit) => mockFetch(url, init),
}));

const mockFetch = jest.fn<Promise<Response>, [string, RequestInit]>();
const environment = { ...process.env };
const client = createQueryClient();
const imageId = "00000000-0000-4000-8000-000000000022";
const overviewPath = "/administration/announcements";
const id = "00000000-0000-4000-8000-000000000033";
const publicationPath = `${overviewPath}/${id}`;
const imagePath = `${overviewPath}/images/${imageId}`;
const overview = { today: "2026-06-10", hasDraft: true, scheduled: [] };
const draft = {
  message: { wordingMode: "shared", images: [], text: "Brouillon" },
};

const publication = {
  id,
  stage: "active" as const,
  startsAt: "2026-06-08T22:00:00Z",
  endsAt: "2026-06-11T22:00:00Z",
  message: { wordingMode: "shared" as const, images: [], title: "En ligne" },
};

function Providers({ children }: PropsWithChildren) {
  return (
    <QueryClientProvider client={client}>
      <ApplicationAccessProvider>
        <AccountSessionProvider>{children}</AccountSessionProvider>
      </ApplicationAccessProvider>
    </QueryClientProvider>
  );
}

function useEditor() {
  return {
    client: useQueryClient(),
    overview: useAnnouncementOverview(),
    draft: useAnnouncementDraft(),
    actions: useAnnouncementActions(),
  };
}

beforeEach(() => {
  Object.assign(process.env, {
    EXPO_PUBLIC_AUTH0_DOMAIN: "identity.example.invalid",
    EXPO_PUBLIC_AUTH0_CLIENT_ID: "mobile-test",
    EXPO_PUBLIC_API_URL: "https://api.example.invalid",
  });
  mockAuth0.hasValidCredentials.mockResolvedValue(true);
  mockAuth0.getCredentials.mockResolvedValue(credentialsFor("auth0|operator"));
  mockFetch.mockImplementation(async (url) => {
    switch (new URL(url).pathname) {
      case "/application-access":
        return Response.json(applicationAccessResponse());
      case "/accounts/me":
        return Response.json(
          accountResponse({ permissions: { manageAnnouncements: true } }),
        );
      case overviewPath:
        return Response.json(overview);
      case `${overviewPath}/draft`:
        return Response.json({ draft });
      case publicationPath:
        return Response.json(publication);
      case imagePath:
        return new Response(null, { status: 403 });
      default:
        throw new Error("Unexpected request");
    }
  });
});

afterEach(async () => {
  await cleanup();
  client.clear();
  process.env = { ...environment };
});

it("withdraws the draft and schedule on private media refusal, even during refresh", async () => {
  const { result, rerender } = await renderHook(
    (url: string) => ({
      ...useEditor(),
      image: useOperatorImage({ id: imageId, width: 10, height: 20, url }),
    }),
    { wrapper: Providers, initialProps: "https://other.invalid" + imagePath },
  );
  await waitFor(() => expect(result.current.draft.data?.draft).toEqual(draft));
  expect(result.current.overview.data).toEqual(overview);
  expect(mockFetch.mock.calls.some(([url]) => url.endsWith(imagePath))).toBe(
    false,
  );

  const refresh = Promise.withResolvers<Response>();
  mockFetch.mockClear().mockReturnValueOnce(refresh.promise);
  const pending = result.current.overview.refetch();
  await waitFor(() => expect(mockFetch).toHaveBeenCalledTimes(1));
  await rerender(imagePath);
  await waitFor(() =>
    expect(result.current.draft.error).toMatchObject({ status: 403 }),
  );
  await act(async () => {
    refresh.resolve(Response.json(overview));
    await pending;
  });

  expect(result.current.draft.data).toBeUndefined();
  expect(result.current.overview.data).toBeUndefined();
  expect(result.current.overview.error).toMatchObject({ status: 403 });
});

it("permits another explicit save after a lost response and refreshes the schedule only after acceptance", async () => {
  const { result } = await renderHook(useEditor, { wrapper: Providers });
  await waitFor(() => expect(result.current.draft.data?.draft).toEqual(draft));
  mockFetch.mockClear();
  const body = {
    metadata: { message: { wordingMode: "shared" as const, images: [] } },
  };
  mockFetch.mockRejectedValueOnce(new Error("Lost response"));
  await act(async () => {
    await expect(
      result.current.actions.save.mutateAsync(body),
    ).rejects.toMatchObject({ kind: "network" });
  });
  expect(mockFetch).toHaveBeenCalledTimes(1);

  mockFetch.mockResolvedValueOnce(Response.json(draft));
  await act(async () => {
    await result.current.actions.save.mutateAsync(body);
  });
  await waitFor(() => expect(mockFetch).toHaveBeenCalledTimes(3));
  expect(
    mockFetch.mock.calls.map(([url, init]) => [
      init.method,
      new URL(url).pathname,
    ]),
  ).toEqual([
    ["PUT", overviewPath + "/draft"],
    ["PUT", overviewPath + "/draft"],
    ["GET", overviewPath],
  ]);
});

it("retries a correction only on demand and keeps a failed refresh separate from the accepted change", async () => {
  const { result } = await renderHook(
    () => ({
      ...useEditor(),
      target: useEditableAnnouncement(id),
    }),
    { wrapper: Providers },
  );
  await waitFor(() => expect(result.current.target.data).toEqual(publication));
  const change = {
    id,
    data: {
      metadata: {
        expectedStage: publication.stage,
        message: { ...publication.message, title: "Correction" },
        endDate: "2026-06-12",
      },
    },
  };
  mockFetch.mockClear().mockRejectedValueOnce(new Error("Lost response"));
  await act(async () => {
    await expect(
      result.current.actions.change.mutateAsync(change),
    ).rejects.toMatchObject({ kind: "network" });
  });
  expect(mockFetch).toHaveBeenCalledTimes(1);

  mockFetch
    .mockResolvedValueOnce(
      Response.json({ ...publication, message: change.data.metadata.message }),
    )
    .mockResolvedValueOnce(new Response(null, { status: 400 }));
  await act(async () => {
    await result.current.actions.change.mutateAsync(change);
  });
  await waitFor(() => expect(result.current.overview.isError).toBe(true));
  expect(result.current.actions.change.isSuccess).toBe(true);
  expect(result.current.draft.data?.draft).toEqual(draft);
  expect(
    mockFetch.mock.calls.map(([url, init]) => [
      init.method,
      new URL(url).pathname,
    ]),
  ).toEqual([
    ["PUT", publicationPath],
    ["PUT", publicationPath],
    ["GET", overviewPath],
  ]);
});

it.each(["scheduled", "active"] as const)(
  "removes only the requested %s publication",
  async (stage) => {
    const { result } = await renderHook(
      () => ({
        overview: useAnnouncementOverview(),
        remove: useRemoveAnnouncement(),
      }),
      { wrapper: Providers },
    );
    await waitFor(() => expect(result.current.overview.data).toEqual(overview));
    mockFetch
      .mockClear()
      .mockResolvedValueOnce(new Response(null, { status: 204 }));
    await act(async () => {
      await result.current.remove.mutateAsync({ id, stage });
    });
    await waitFor(() => expect(mockFetch).toHaveBeenCalledTimes(2));
    expect(mockFetch).toHaveBeenNthCalledWith(
      1,
      expect.stringContaining(`${publicationPath}?stage=${stage}`),
      expect.objectContaining({ method: "DELETE" }),
    );
    expect(mockFetch).toHaveBeenNthCalledWith(
      2,
      expect.stringContaining(overviewPath),
      expect.objectContaining({ method: "GET" }),
    );
  },
);

it("does not discard a draft if the same principal changes accounts during credential preparation", async () => {
  const { result } = await renderHook(useEditor, { wrapper: Providers });
  await waitFor(() => expect(result.current.draft.data?.draft).toEqual(draft));
  mockAuth0.getCredentials.mockImplementationOnce(async () => {
    result.current.client.setQueryData(
      getGetMyAccountQueryKey(),
      accountResponse({
        accountId: "00000000-0000-4000-8000-000000000002",
        permissions: { manageAnnouncements: true },
      }),
    );
    return credentialsFor("auth0|operator");
  });
  await act(async () => {
    await expect(
      result.current.actions.discard.mutateAsync(),
    ).rejects.toMatchObject({ kind: "cancelled" });
  });
  expect(
    mockFetch.mock.calls.some(([, init]) => init.method === "DELETE"),
  ).toBe(false);
});
