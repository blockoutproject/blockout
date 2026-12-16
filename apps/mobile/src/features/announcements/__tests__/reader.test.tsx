import type { PropsWithChildren } from "react";
import { QueryClientProvider } from "@tanstack/react-query";
import {
  act,
  cleanup,
  renderHook,
  waitFor,
} from "@testing-library/react-native";
import {
  ApplicationAccessProvider,
  useApplicationAccess,
} from "@/features/access/queries/use-application-access";
import { applicationAccessResponse } from "@/shared/api/test-support/application-access";
import { createQueryClient } from "@/shared/query/query-client";
import {
  useAnnouncementImage,
  useCurrentAnnouncement,
  useRecordAnnouncementEvent,
} from "../api/reader";

jest.mock("@/features/accounts/current-account", () => ({
  useAccountSession: () => mockSession,
}));
jest.mock("@/shared/api/binary-image-preview", () => ({
  binaryImagePreview: async () => "data:image/png;base64,c3ludGhldGlj",
}));
jest.mock("expo/fetch", () => ({
  fetch: (url: string, init: RequestInit) => mockFetch(url, init),
}));

const mockSession = {
  subject: "auth0|operator",
  accountId: "00000000-0000-4000-8000-000000000001",
  getCredentials: jest.fn(async () => ({ accessToken: "synthetic" })),
};
const mockFetch = jest.fn<Promise<Response>, [string, RequestInit]>();
const client = createQueryClient();
const environment = { ...process.env };
const id = "00000000-0000-4000-8000-000000000002";
const imageId = "00000000-0000-4000-8000-000000000003";
const path = `/announcements/${id}/images/${imageId}`;

function Providers({ children }: PropsWithChildren) {
  return (
    <QueryClientProvider client={client}>
      <ApplicationAccessProvider>{children}</ApplicationAccessProvider>
    </QueryClientProvider>
  );
}

beforeEach(() => {
  process.env.EXPO_PUBLIC_API_URL = "https://api.example.invalid";
  mockFetch
    .mockReset()
    .mockResolvedValueOnce(Response.json(applicationAccessResponse()));
});

afterEach(async () => {
  await cleanup();
  client.clear();
  process.env = { ...environment };
});

it("only adds credentials for personal bypass and keeps its result separate", async () => {
  const { result } = await renderHook(
    () => {
      const { refetch, data } = useCurrentAnnouncement(false).query;
      return {
        access: useApplicationAccess(),
        refetch,
        data,
        record: useRecordAnnouncementEvent(),
      };
    },
    { wrapper: Providers },
  );
  await waitFor(() =>
    expect(result.current.access.snapshot.complete).toBeDefined(),
  );
  mockFetch.mockClear().mockResolvedValueOnce(Response.json({}));
  await act(async () => {
    await result.current.refetch();
  });
  await waitFor(() => expect(result.current.data).toEqual({}));
  expect(mockSession.getCredentials).not.toHaveBeenCalled();
  expect(
    new Headers(mockFetch.mock.calls[0][1].headers).has("Authorization"),
  ).toBe(false);

  const changed = applicationAccessResponse();
  changed.maintenance.active = true;
  mockFetch.mockResolvedValueOnce(Response.json(changed));
  await act(async () => {
    await result.current.access.retry();
    result.current.access.requestBypass(mockSession, true);
  });
  await waitFor(() => expect(result.current.data).toBeUndefined());
  mockFetch
    .mockClear()
    .mockResolvedValueOnce(Response.json({}))
    .mockRejectedValueOnce(new Error("Lost count"));
  await act(async () => {
    await result.current.refetch();
    result.current.record(id, "link-click");
  });
  expect(mockFetch).toHaveBeenCalledTimes(2);
  for (const [, init] of mockFetch.mock.calls) {
    const headers = new Headers(init.headers);
    expect(headers.get("Authorization")).toBe("Bearer synthetic");
    expect(headers.get("Blockout-Maintenance-Bypass")).toBe("true");
  }
});

it("only loads the current publication's own image on the backend origin", async () => {
  const { result, rerender } = await renderHook(
    (url: string) => ({
      access: useApplicationAccess(),
      image: useAnnouncementImage(id, {
        id: imageId,
        width: 10,
        height: 20,
        url,
      }),
    }),
    { wrapper: Providers, initialProps: "https://other.invalid" + path },
  );
  await waitFor(() =>
    expect(result.current.access.snapshot.complete).toBeDefined(),
  );
  await rerender(path.replace(id, mockSession.accountId));
  expect(mockFetch).toHaveBeenCalledTimes(1);

  mockFetch.mockResolvedValueOnce(new Response("synthetic image"));
  await rerender(path);
  await waitFor(() => expect(result.current.image.uri).toMatch(/^data:image/));
  expect(result.current.image.cacheInMemory).toBe(true);
  expect(mockFetch.mock.calls[1][0]).toBe(
    process.env.EXPO_PUBLIC_API_URL + path,
  );
  expect(mockSession.getCredentials).not.toHaveBeenCalled();

  // A warm cache must not admit a different origin or a different publication.
  await rerender("https://other.invalid" + path);
  expect(result.current.image.uri).toBeUndefined();
  await rerender(path.replace(id, mockSession.accountId));
  expect(result.current.image.uri).toBeUndefined();
  await rerender(path);
  expect(result.current.image.uri).toMatch(/^data:image/);
  expect(mockFetch).toHaveBeenCalledTimes(2);
});
