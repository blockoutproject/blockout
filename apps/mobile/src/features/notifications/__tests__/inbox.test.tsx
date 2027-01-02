import { InfiniteQueryObserver, MutationObserver } from "@tanstack/react-query";
import { waitFor } from "@testing-library/react-native";
import { createQueryClient } from "@/shared/query/query-client";
import { createInboxQueries } from "../api/inbox-queries";
import { createReadNotificationOptions } from "../api/inbox-mutations";
import { getNotificationKeys } from "../api/notification-keys";
import { notificationResponse } from "../test-support/notification-data";
import { expireInbox } from "../state/inbox-expiry";

const mockFetch = jest.fn();
jest.mock("expo/fetch", () => ({
  fetch: (...args: unknown[]) => mockFetch(...args),
}));
const originalUrl = process.env.EXPO_PUBLIC_API_URL;
let client: ReturnType<typeof createQueryClient>;
const row = notificationResponse();

/** Captured owner with real Query/generated consumers; only HTTP and credentials are controlled. */
function context() {
  const owner = { subject: "auth0|owner", accountId: row.id };
  const queries = createInboxQueries(owner, async (signal?: AbortSignal) => ({
    signal,
  }));
  return { owner, queries };
}

beforeEach(() => {
  jest.useFakeTimers({ now: new Date("2026-10-27T12:00:00Z") });
  process.env.EXPO_PUBLIC_API_URL = "https://api.example.invalid";
  client = createQueryClient();
  client.setDefaultOptions({
    ...client.getDefaultOptions(),
    queries: { retry: false },
  });
  mockFetch.mockReset();
});

afterEach(async () => {
  client.clear();
  await jest.runOnlyPendingTimersAsync();
  jest.useRealTimers();
  if (originalUrl === undefined) {
    delete process.env.EXPO_PUBLIC_API_URL;
  } else {
    process.env.EXPO_PUBLIC_API_URL = originalUrl;
  }
});

it("invalidates the inbox after a successful read without rewriting retained rows", async () => {
  // Given
  const { owner, queries } = context();
  client.setQueryData(queries.inbox.queryKey, {
    pages: [{ notifications: [row] }],
    pageParams: [undefined],
  });
  mockFetch.mockResolvedValueOnce(Response.json({ ...row, read: true }));
  const command = new MutationObserver(
    client,
    createReadNotificationOptions(client, owner, queries),
  );
  // When
  await command.mutate(row.id);
  // Then: the next ordinary read owns the representation, not a local monotone overlay.
  expect(
    client.getQueryData(queries.inbox.queryKey)?.pages[0].notifications[0].read,
  ).toBe(false);
  expect(client.getQueryState(queries.inbox.queryKey)?.isInvalidated).toBe(
    true,
  );
  expect(mockFetch.mock.calls.map(([, init]) => init.method)).toEqual([
    "PATCH",
  ]);
});

it("reports a lost acknowledgement and permits a later explicit true-only attempt", async () => {
  // Given
  const { owner, queries } = context();
  mockFetch.mockRejectedValueOnce(new TypeError("lost response"));
  const command = new MutationObserver(
    client,
    createReadNotificationOptions(client, owner, queries),
  );
  // When
  await expect(command.mutate(row.id)).rejects.toMatchObject({
    kind: "network",
  });
  // Then
  expect(mockFetch.mock.calls.map(([, init]) => init.method)).toEqual([
    "PATCH",
  ]);
  // When
  mockFetch.mockResolvedValueOnce(Response.json({ ...row, read: true }));
  await command.mutate(row.id);
  // Then
  expect(mockFetch.mock.calls.map(([, init]) => init.method)).toEqual([
    "PATCH",
    "PATCH",
  ]);
});

it("reports a failed read action without waiting for ordinary refreshes", async () => {
  // Given: real Query observers retain the inbox while only HTTP is controlled.
  const { owner, queries } = context();
  client.setQueryData(queries.inbox.queryKey, {
    pages: [{ notifications: [row] }],
    pageParams: [undefined],
  });
  const inbox = new InfiniteQueryObserver(client, {
    ...queries.inbox,
    staleTime: Infinity,
  });
  const stopInbox = inbox.subscribe(() => undefined);
  const command = new MutationObserver(
    client,
    createReadNotificationOptions(client, owner, queries),
  );
  const stopCommand = command.subscribe(() => undefined);
  const feedback = jest.fn();
  const refreshedInbox = Promise.withResolvers<Response>();
  mockFetch.mockImplementation(async (_url: string, init: RequestInit) => {
    if (init.method === "PATCH") {
      throw new TypeError("lost read response");
    }
    return refreshedInbox.promise;
  });

  // When: the explicit PATCH fails while the invalidated GET remains in flight.
  const attempt = command
    .mutate(row.id, { onError: feedback })
    .catch(() => undefined);
  try {
    await waitFor(() => expect(feedback).toHaveBeenCalledTimes(1));

    // Then: the tap reports failure without waiting for those reads or replaying the write.
    expect(command.getCurrentResult().isError).toBe(true);
    expect(inbox.getCurrentResult().isFetching).toBe(true);
    expect(
      mockFetch.mock.calls.filter(([, init]) => init.method === "PATCH"),
    ).toHaveLength(1);
    expect(inbox.getCurrentResult().data?.pages[0].notifications).toEqual([
      row,
    ]);
  } finally {
    refreshedInbox.resolve(Response.json({ notifications: [row] }));
    await attempt;
    stopCommand();
    stopInbox();
  }
});

it("does not restore a known missing row from an older page", async () => {
  // Given
  const { owner, queries } = context();
  client.setQueryData(queries.inbox.queryKey, {
    pages: [{ notifications: [row] }],
    pageParams: [undefined],
  });
  const delayed = Promise.withResolvers<Response>();
  const delayedRead = jest.fn(() => delayed.promise);
  mockFetch.mockImplementationOnce(delayedRead);
  const old = client.fetchInfiniteQuery(queries.inbox).catch(() => undefined);
  await waitFor(() => expect(delayedRead).toHaveBeenCalledTimes(1));
  mockFetch.mockResolvedValueOnce(new Response(null, { status: 404 }));
  const command = new MutationObserver(
    client,
    createReadNotificationOptions(client, owner, queries),
  );

  // When
  await command.mutate(row.id).catch(() => undefined);
  delayed.resolve(Response.json({ notifications: [row] }));
  await old;

  // Then
  expect(
    client.getQueryData(queries.inbox.queryKey)?.pages[0].notifications ?? [],
  ).toEqual([]);
});

it.each([401, 403])(
  "withdraws only the captured inbox when a read command receives %s during a refresh",
  async (status) => {
    // Given
    const { owner, queries } = context();
    const other = getNotificationKeys({
      subject: "auth0|other",
      accountId: "00000000-0000-4000-8000-000000000239",
    });
    mockFetch.mockResolvedValueOnce(Response.json({ notifications: [row] }));
    const list = new InfiniteQueryObserver(client, {
      ...queries.inbox,
      enabled: (query) => query.state.status !== "error",
    });
    const delayed = Promise.withResolvers<Response>();
    const command = new MutationObserver(
      client,
      createReadNotificationOptions(client, owner, queries),
    );
    const stopList = list.subscribe(() => undefined);
    let refresh: Promise<unknown> | undefined;

    try {
      await waitFor(() => expect(list.getCurrentResult().isSuccess).toBe(true));
      const retained = list.getCurrentResult().data;
      client.setQueryData(other.inbox, retained);
      mockFetch
        .mockImplementationOnce(() => delayed.promise)
        .mockResolvedValueOnce(new Response(null, { status }));
      refresh = list.refetch();
      await waitFor(() => expect(mockFetch).toHaveBeenCalledTimes(2));

      // When
      await expect(command.mutate(row.id)).rejects.toMatchObject({ status });

      // Then
      expect(mockFetch.mock.calls[1]?.[1].signal?.aborted).toBe(true);
      expect(list.getCurrentResult()).toMatchObject({
        status: "error",
        fetchStatus: "idle",
        error: { status },
        data: undefined,
      });
      expect(client.getQueryData(other.inbox)).toEqual(retained);
    } finally {
      delayed.resolve(Response.json({ notifications: [row] }));
      stopList();
      await refresh;
    }

    expect(client.getQueryData(queries.inbox.queryKey)).toBeUndefined();
    const inboxPath = `/accounts/${owner.accountId}/notifications`;
    expect(
      mockFetch.mock.calls.map(([url, init]) => [
        init.method,
        new URL(String(url)).pathname,
      ]),
    ).toEqual([
      ["GET", inboxPath],
      ["GET", inboxPath],
      ["PATCH", `${inboxPath}/${row.id}`],
    ]);
  },
);

it("withdraws the retained inbox while the refused GET settles its own error", async () => {
  // Given
  const { queries } = context();
  mockFetch.mockResolvedValueOnce(Response.json({ notifications: [row] }));
  await client.fetchInfiniteQuery(queries.inbox);
  mockFetch.mockResolvedValueOnce(new Response(null, { status: 404 }));

  // When
  await expect(client.fetchInfiniteQuery(queries.inbox)).rejects.toMatchObject({
    status: 404,
  });

  // Then
  expect(mockFetch.mock.calls[1]?.[1].signal?.aborted).toBe(false);
  expect(client.getQueryState(queries.inbox.queryKey)).toMatchObject({
    status: "error",
    fetchStatus: "idle",
    data: undefined,
  });
  expect(mockFetch.mock.calls.map(([, init]) => init.method)).toEqual([
    "GET",
    "GET",
  ]);
});

it.each([
  ["2026-03-03T08:00:00Z", "2026-04-01T08:00:00Z"],
  ["2026-10-02T08:00:00Z", "2026-10-31T08:00:00Z"],
])(
  "expires receipts created at %s after exactly 29 elapsed days across a clock change",
  async (createdAt, expiresAt) => {
    // Given
    const { queries } = context();
    const receipt = { ...row, createdAt };
    const cutoff = Date.parse(expiresAt);
    mockFetch.mockResolvedValueOnce(
      Response.json({ notifications: [receipt] }),
    );
    jest.setSystemTime(cutoff - 1);
    const before = await client.fetchInfiniteQuery(queries.inbox);
    expect(before.pages[0].notifications).toEqual([receipt]);

    // When
    jest.setSystemTime(cutoff);
    expireInbox(client, queries);

    // Then
    expect(
      client.getQueryData(queries.inbox.queryKey)?.pages[0].notifications,
    ).toEqual([]);

    // When a later response contains both receipts, only the new one can enter the cache.
    const current = {
      ...row,
      id: "00000000-0000-4000-8000-000000000239",
      createdAt: expiresAt,
    };
    mockFetch.mockResolvedValueOnce(
      Response.json({ notifications: [current, receipt] }),
    );
    const incoming = await client.fetchInfiniteQuery(queries.inbox);

    // Then
    expect(incoming.pages[0].notifications).toEqual([current]);
  },
);

it("does not restore expired content when a pending page is cancelled after ordinary filtering", async () => {
  // Given
  const { queries } = context();
  const deadline = Date.now() + 1000;
  const expiring = {
    ...row,
    createdAt: new Date(deadline - 29 * 86_400_000).toISOString(),
  };
  client.setQueryData(queries.inbox.queryKey, {
    pages: [{ notifications: [expiring] }],
    pageParams: [undefined],
  });
  const delayedPage = Promise.withResolvers<Response>();
  const readPage = jest.fn(() => delayedPage.promise);
  mockFetch.mockImplementation(readPage);
  const page = client.fetchInfiniteQuery(queries.inbox).catch(() => undefined);
  await waitFor(() => expect(readPage).toHaveBeenCalledTimes(1));
  expect(Date.now()).toBeLessThan(deadline);

  // When
  jest.setSystemTime(deadline);
  expireInbox(client, queries);
  await client.cancelQueries({ queryKey: queries.inbox.queryKey, exact: true });
  delayedPage.resolve(Response.json({ notifications: [expiring] }));
  await page;

  // Then
  expect(
    client.getQueryData(queries.inbox.queryKey)?.pages[0].notifications,
  ).toEqual([]);
});

it("keeps other notifications when a member is missing and refresh fails", async () => {
  // Given
  const { owner, queries } = context();
  const survivor = { ...row, id: "00000000-0000-4000-8000-000000000239" };
  let initial = true;
  mockFetch.mockImplementation(async (_url, init) => {
    if (init.method === "PATCH") {
      return new Response(null, { status: 404 });
    }
    if (!initial) {
      throw new TypeError("offline during refresh");
    }
    return Response.json({ notifications: [row, survivor] });
  });
  const list = new InfiniteQueryObserver(client, queries.inbox);
  const stopList = list.subscribe(() => undefined);
  await list.refetch();
  expect(
    client.getQueryData(queries.inbox.queryKey)?.pages[0].notifications,
  ).toHaveLength(2);
  const command = new MutationObserver(
    client,
    createReadNotificationOptions(client, owner, queries),
  );
  initial = false;
  try {
    // When
    await expect(command.mutate(row.id)).rejects.toMatchObject({ status: 404 });
    // Then
    expect(
      client.getQueryData(queries.inbox.queryKey)?.pages[0].notifications,
    ).toEqual([survivor]);
    await waitFor(() => {
      expect(list.getCurrentResult().error).toMatchObject({ kind: "network" });
    });
    expect(
      mockFetch.mock.calls.filter(([, init]) => init.method === "PATCH"),
    ).toHaveLength(1);
    expect(
      mockFetch.mock.calls.filter(([, init]) => init.method === "GET"),
    ).toHaveLength(2);
  } finally {
    stopList();
  }
});

it("keeps a full-read failure when a missing member is removed locally", async () => {
  // Given: Query retains an authorized page behind a failed full-read state.
  const { owner, queries } = context();
  const survivor = { ...row, id: "00000000-0000-4000-8000-000000000239" };
  mockFetch.mockResolvedValueOnce(
    Response.json({ notifications: [row, survivor] }),
  );
  await client.fetchInfiniteQuery(queries.inbox);
  mockFetch.mockRejectedValueOnce(new TypeError("Full read unavailable"));
  await client.fetchInfiniteQuery(queries.inbox).catch(() => undefined);
  const error = client.getQueryState(queries.inbox.queryKey)?.error;
  mockFetch.mockResolvedValueOnce(new Response(null, { status: 404 }));
  const command = new MutationObserver(
    client,
    createReadNotificationOptions(client, owner, queries),
  );

  // When
  await command.mutate(row.id).catch(() => undefined);

  // Then: removing one known missing entry does not certify the remainder of the failed read.
  expect(client.getQueryState(queries.inbox.queryKey)).toMatchObject({
    status: "error",
    error,
    fetchStatus: "idle",
  });
  expect(
    client.getQueryData(queries.inbox.queryKey)?.pages[0].notifications,
  ).toEqual([survivor]);
  expect(mockFetch).toHaveBeenCalledTimes(3);
});
