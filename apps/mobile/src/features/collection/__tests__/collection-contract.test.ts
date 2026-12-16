import { InfiniteQueryObserver, QueryClient } from "@tanstack/react-query";
import { createQueryClient } from "@/shared/query/query-client";
import { createCollectionQueries } from "../api/collection-queries";
import {
  getCollectionControl,
  listCollectionResults,
} from "../../../../.generated/mobile";
import type {
  CollectionControlResponse,
  CollectionResultResponse,
  CollectionSeasonResponse,
  SourceBindingResponse,
} from "../../../../.generated/schemas/index.zod";

const control: CollectionControlResponse = {
  id: "00000000-0000-4000-8000-000000000001",
  family: "club-sheets",
  enabled: false,
  pendingRequestId: null,
  lastAttemptAt: null,
  lastSuccessAt: null,
};
const ffvbBinding: SourceBindingResponse = {
  id: "00000000-0000-4000-8000-000000000005",
  seasonId: "00000000-0000-4000-8000-000000000006",
  provider: "ffvb",
  organizerReference: "ABCCS",
  label: "Championnats nationaux",
  candidateUrl: null,
  acceptedUrl: "https://provider.example.invalid/official",
  locked: true,
  validation: "qualified",
  validatedAt: null,
  seasonEvidence: "2026/2027",
  reason: null,
  launched: false,
};
const originalApiUrl = process.env.EXPO_PUBLIC_API_URL;
const mockFetch = jest.fn<
  Promise<Response>,
  [RequestInfo | URL, RequestInit?]
>();
jest.mock("expo/fetch", () => ({
  fetch: (url: RequestInfo | URL, options?: RequestInit) =>
    mockFetch(url, options),
}));

beforeEach(() => {
  process.env.EXPO_PUBLIC_API_URL = "https://api.example.invalid";
  mockFetch.mockReset();
});
afterEach(() => {
  if (originalApiUrl === undefined) {
    delete process.env.EXPO_PUBLIC_API_URL;
  } else {
    process.env.EXPO_PUBLIC_API_URL = originalApiUrl;
  }
});

it("accepts explicit nullable evidence and additive fields through the generated client", async () => {
  // Given
  mockFetch.mockResolvedValue(Response.json({ ...control, future: true }));

  // When
  const result = await getCollectionControl(control.id);

  // Then
  expect(result).toMatchObject(control);
  expect(result).not.toHaveProperty("cycle");
  expect(result).not.toHaveProperty("seasonId");
});

it("reads legacy result pages and preserves new search criteria and evidence", async () => {
  // Given
  const controlId = "00000000-0000-4000-8000-000000000004";
  const row: CollectionResultResponse = {
    scopeId: "00000000-0000-4000-8000-000000000002",
    scopeLabel: "D1 masculine \u00B7 Saison régulière",
    stage: "calendar",
    phase: "acquisition",
    outcome: "failed",
    observedAt: "2026-10-24T12:00:00Z",
    lastSuccessAt: null,
    reasonType: "urn:blockout:acquisition:technical",
  };
  const legacy = { items: [row], page: 0, hasNext: true };
  const source = {
    id: "00000000-0000-4000-8000-000000000003",
    label: "D1 masculine",
    phaseReference: "42",
  };
  const filtered = {
    items: [{ ...row, source }],
    page: 0,
    hasNext: false,
    summary: { success: 12, partial: 2, failed: 1, unconfirmed: 0 },
  };
  mockFetch
    .mockResolvedValueOnce(Response.json(legacy))
    .mockResolvedValueOnce(Response.json(filtered));

  // When
  const previousPage = await listCollectionResults(controlId, { size: 1 });
  const filteredPage = await listCollectionResults(controlId, {
    size: 1,
    query: "régulière calendrier",
    status: "failed",
    sourceId: source.id,
    stage: "calendar",
  });

  // Then
  expect(previousPage).toEqual(legacy);
  expect(filteredPage).toEqual(filtered);
  const request = new URL(String(mockFetch.mock.calls[1][0]));
  expect(Object.fromEntries(request.searchParams)).toEqual({
    size: "1",
    query: "régulière calendrier",
    status: "failed",
    sourceId: source.id,
    stage: "calendar",
  });
});

it("cancels the results read when the last observer leaves during credential retrieval", async () => {
  // Given
  const client = createQueryClient();
  const credentials = Promise.withResolvers<RequestInit>();
  const request = jest.fn(() => credentials.promise);
  const queries = createCollectionQueries({ enabled: true, request });
  mockFetch.mockResolvedValue(
    Response.json({ items: [], page: 0, hasNext: false }),
  );
  const observer = new InfiniteQueryObserver(
    client,
    queries.results(control.id),
  );
  const unsubscribe = observer.subscribe(() => {});
  const read = observer.refetch({ cancelRefetch: false });

  try {
    // When
    unsubscribe();
    credentials.resolve({
      headers: { Authorization: "Bearer synthetic-token" },
    });
    await read;

    // Then
    expect(request).toHaveBeenCalledTimes(1);
    expect(mockFetch).not.toHaveBeenCalled();
  } finally {
    client.clear();
  }
});

it("rejects a mixed-provider source list before admitting any rows to Query", async () => {
  // Given
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  const unknown = {
    ...ffvbBinding,
    id: "00000000-0000-4000-8000-000000000009",
    provider: "unknown-provider",
    organizerReference: "future",
    label: "Future source",
  };
  const options = createCollectionQueries({
    enabled: true,
    request: async () => ({}),
  }).sources(ffvbBinding.seasonId);
  mockFetch
    .mockResolvedValueOnce(Response.json({ items: [ffvbBinding, unknown] }))
    .mockResolvedValueOnce(Response.json({ items: [ffvbBinding] }));

  try {
    // When
    const mixedRead = client.fetchQuery(options);

    // Then
    await expect(mixedRead).rejects.toMatchObject({ kind: "schema" });
    expect(client.getQueryData(options.queryKey)).toBeUndefined();

    // When
    const supportedRead = await client.fetchQuery(options);

    // Then
    expect(supportedRead).toEqual({ items: [ffvbBinding] });
    expect(client.getQueryData(options.queryKey)).toEqual({
      items: [ffvbBinding],
    });
  } finally {
    client.clear();
  }
});

it.each([
  ["an unknown family", { family: "unknown" }],
  ["an omitted required nullable timestamp", { lastSuccessAt: undefined }],
  ["a null optional season", { seasonId: null }],
  ["an invalid known timestamp", { lastAttemptAt: "not-a-date" }],
  ["an impossible calendar date", { lastAttemptAt: "2026-02-31T12:00:00Z" }],
])(
  "rejects %s before accepting collection state",
  async (_scenario, invalid) => {
    // Given
    mockFetch.mockResolvedValue(
      new Response(JSON.stringify({ ...control, ...invalid }), {
        headers: { "Content-Type": "application/json" },
      }),
    );

    // When
    const request = getCollectionControl(control.id);

    // Then
    await expect(request).rejects.toMatchObject({ kind: "schema" });
  },
);

it.each([403, 404])(
  "shows the current technical error after a %i withdrawal without restoring the season",
  async (status) => {
    // Given
    const client = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });
    const season: CollectionSeasonResponse = {
      id: control.id,
      label: "2026/2027",
      startYear: 2026,

      state: "active",
    };
    const options = createCollectionQueries({
      enabled: true,
      request: async () => ({}),
    }).season(season.id);
    client.setQueryData(options.queryKey, season);
    mockFetch.mockResolvedValue(
      Response.json({ status, title: "Refused" }, { status }),
    );

    try {
      // When
      await expect(client.fetchQuery(options)).rejects.toMatchObject({
        status,
      });

      // Then
      expect(client.getQueryData(options.queryKey)).toBeUndefined();

      // When
      mockFetch.mockResolvedValue(
        Response.json({ status: 503, title: "Unavailable" }, { status: 503 }),
      );
      await expect(client.fetchQuery(options)).rejects.toMatchObject({
        status: 503,
      });

      // Then
      expect(client.getQueryState(options.queryKey)?.error).toMatchObject({
        status: 503,
      });
      expect(client.getQueryData(options.queryKey)).toBeUndefined();
    } finally {
      client.clear();
    }
  },
);
