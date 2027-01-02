import type { QueryClient } from "@tanstack/react-query";
import { waitFor } from "@testing-library/react-native";
import { createQueryClient } from "@/shared/query/query-client";
import { matchDetail } from "@/features/sporting/test-support/consultation-data";
import {
  createFollowListOptions,
  createPersonalCalendarOptions,
  createFollowOptionsQueryOptions,
} from "../api/personal-queries";
import type { FollowingOwner } from "../api/following-keys";
import type { TeamSummaryResponse } from "../../../../.generated/schemas/index.zod";

jest.mock("expo/fetch", () => ({
  fetch: (url: string, request?: RequestInit) => mockFetch(url, request),
}));
const mockFetch = jest.fn<Promise<Response>, [string, RequestInit?]>();
const environment = { ...process.env };
const accountId = "00000000-0000-4000-8000-000000000229";
const season = {
  id: "00000000-0000-4000-8000-000000000001",
  label: "2026/2027",
  startYear: 2026,
};
let client: QueryClient;
let owner: FollowingOwner;

/** Controlled I/O preparation preserves actual generated transport and session validation. */
async function request(signal?: AbortSignal) {
  return { signal };
}

const team: TeamSummaryResponse = {
  team: { id: "00000000-0000-4000-8000-000000000001", name: "Équipe 1" },
  season,
  classification: {},
  professional: false,
};

beforeEach(() => {
  client = createQueryClient();
  client.setDefaultOptions({ queries: { retry: false } });
  owner = {
    accountId,
    subject: "auth0|original",
  };
  process.env.EXPO_PUBLIC_API_URL = "https://api.example.invalid";
  mockFetch.mockReset();
});
afterEach(() => {
  client.clear();
  process.env = { ...environment };
});

it("keeps a seasonal NotFound ordinary without rereading options", async () => {
  // Given
  mockFetch.mockResolvedValueOnce(new Response(null, { status: 404 }));
  const options = createFollowListOptions(owner, request, "team", season.id);

  // When
  await expect(client.infiniteQuery(options)).rejects.toBeDefined();

  // Then
  expect(mockFetch).toHaveBeenCalledTimes(1);
  expect(client.getQueryData(options.queryKey)).toBeUndefined();
});

it("retains Teams and its continuation when the independent Pools read needs Retry", async () => {
  // Given
  const teams = createFollowListOptions(owner, request, "team", season.id);
  const pools = createFollowListOptions(owner, request, "pool", season.id);
  const first = { items: [team], nextPage: 1 };
  mockFetch
    .mockResolvedValueOnce(Response.json(first))
    .mockResolvedValueOnce(new Response(null, { status: 503 }))
    .mockResolvedValueOnce(Response.json({ items: [] }));
  await client.infiniteQuery(teams);

  // When
  await expect(client.infiniteQuery(pools)).rejects.toMatchObject({
    status: 503,
  });
  await client.infiniteQuery(pools);

  // Then
  expect(client.getQueryData(teams.queryKey)?.pages).toEqual([first]);
  expect(client.getQueryData(pools.queryKey)?.pages).toEqual([{ items: [] }]);
});

it.each([
  ["list", 404],
  ["list", 403],
  ["calendar", 404],
  ["calendar", 403],
] as const)(
  "withdraws retained personal collections after an original-account %s refusal with status %s",
  async (source, status) => {
    // Given
    const teams = createFollowListOptions(owner, request, "team", undefined);
    const pools = createFollowListOptions(owner, request, "pool", season.id);
    const bypassTeams = createFollowListOptions(
      owner,
      request,
      "team",
      undefined,
      true,
    );
    const calendar = createPersonalCalendarOptions(owner, request, {
      category: "upcoming",
      timeZone: "Europe/Paris",
    });
    const bypassCalendar = createPersonalCalendarOptions(
      owner,
      request,
      { category: "upcoming", timeZone: "Europe/Paris" },
      true,
    );
    const match = matchDetail().match;
    const calendarPage = {
      hasAvailableFollows: true,
      calendar: {
        category: "upcoming",
        timeZone: "Europe/Paris",
        evaluatedAt: "2026-10-29T12:00:00Z",
        days: [
          {
            date: "2026-10-30",
            pools: [{ poolId: match.pool.pool.id, matches: [match] }],
          },
        ],
      },
    };
    mockFetch.mockImplementation(async (url) => {
      if (url.includes("/matches")) {
        return Response.json(calendarPage);
      }
      return Response.json({
        items: url.includes("team-follows")
          ? [team]
          : [
              {
                pool: { id: season.id, name: "Poule" },
                season,
                classification: {},
              },
            ],
      });
    });
    await client.infiniteQuery(teams);
    await client.infiniteQuery(pools);
    await client.infiniteQuery(bypassTeams);
    await client.infiniteQuery(calendar);
    await client.infiniteQuery(bypassCalendar);
    mockFetch.mockImplementation(async () => new Response(null, { status }));

    // When
    await expect(
      source === "list"
        ? client.infiniteQuery({ ...teams, staleTime: 0, pages: 1 })
        : client.infiniteQuery({ ...calendar, staleTime: 0, pages: 1 }),
    ).rejects.toBeDefined();

    // Then
    for (const options of [teams, pools, calendar]) {
      expect(client.getQueryData(options.queryKey)).toBeUndefined();
      expect(client.getQueryState(options.queryKey)?.status).toBe("error");
    }
    expect(client.getQueryData(bypassTeams.queryKey)?.pages[0].items).toEqual([
      team,
    ]);
    expect(client.getQueryData(bypassCalendar.queryKey)?.pages).toEqual([
      calendarPage,
    ]);
  },
);

it("retains followed rows after options omit their season until the list's ordinary refresh", async () => {
  // Given: real generated requests share Query; only their HTTP responses are controlled.
  const selected = createFollowListOptions(owner, request, "team", season.id);
  const all = createFollowListOptions(owner, request, "team", undefined);
  const retained = { items: [team], nextPage: 1 };
  mockFetch.mockImplementation(async () => Response.json(retained));
  await client.infiniteQuery(selected);
  await client.infiniteQuery(all);
  mockFetch.mockResolvedValueOnce(Response.json({ seasons: [] }));

  // When
  await client.fetchQuery(createFollowOptionsQueryOptions(owner, request));

  // Then
  expect(client.getQueryData(selected.queryKey)?.pages).toEqual([retained]);
  expect(client.getQueryData(all.queryKey)?.pages).toEqual([retained]);

  // When
  mockFetch.mockResolvedValueOnce(Response.json({ items: [] }));
  await client.fetchInfiniteQuery({ ...all, staleTime: 0, pages: 1 });

  // Then
  expect(client.getQueryData(all.queryKey)?.pages).toEqual([{ items: [] }]);
  expect(client.getQueryData(selected.queryKey)?.pages).toEqual([retained]);
});

it("lets an independent list read complete after a calendar establishes no available follows", async () => {
  // Given
  const selected = createFollowListOptions(owner, request, "team", season.id);
  const response = Promise.withResolvers<Response>();
  mockFetch.mockReturnValueOnce(response.promise);
  const list = client.infiniteQuery(selected);
  await waitFor(() => expect(mockFetch).toHaveBeenCalledTimes(1));
  mockFetch.mockResolvedValueOnce(
    Response.json({
      hasAvailableFollows: false,
      calendar: {
        category: "upcoming",
        timeZone: "Europe/Paris",
        evaluatedAt: "2026-10-29T12:00:00Z",
        days: [],
      },
    }),
  );

  // When
  await client.infiniteQuery(
    createPersonalCalendarOptions(owner, request, {
      seasonId: season.id,
      category: "upcoming",
      timeZone: "Europe/Paris",
    }),
  );
  response.resolve(Response.json({ items: [team] }));
  await list;

  // Then
  expect(client.getQueryData(selected.queryKey)?.pages).toEqual([
    { items: [team] },
  ]);
  expect(client.getQueryState(selected.queryKey)?.status).toBe("success");
  expect(mockFetch).toHaveBeenCalledTimes(2);
});

it("does not withdraw other seasonal projections after one seasonal NotFound", async () => {
  // Given
  const selected = createFollowListOptions(owner, request, "team", season.id);
  const all = createFollowListOptions(owner, request, "team", undefined);
  mockFetch.mockImplementation(async () => Response.json({ items: [team] }));
  await client.infiniteQuery(selected);
  await client.infiniteQuery(all);
  mockFetch.mockResolvedValueOnce(new Response(null, { status: 404 }));

  // When
  await expect(
    client.fetchInfiniteQuery({ ...selected, staleTime: 0 }),
  ).rejects.toMatchObject({ status: 404 });

  // Then
  expect(client.getQueryState(selected.queryKey)?.status).toBe("error");
  expect(client.getQueryData(all.queryKey)?.pages).toEqual([{ items: [team] }]);
});
