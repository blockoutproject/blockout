import type {
  ClubDetailResponse,
  ClubSearchResponse,
  PoolSearchResponse,
  TeamSearchResponse,
} from "../../../../.generated/schemas/index.zod";

export const firstId = "aaaaaaaa-0000-4000-8000-000000000001";

export const secondId = "bbbbbbbb-0000-4000-8000-000000000002";

export const season = { id: firstId, label: "2026/2027", startYear: 2026 };

/** Namesakes have different destinations. Each scenario supplies its own cursor. */
export const clubResults: ClubSearchResponse = {
  clubs: [
    { club: { id: firstId, name: "Volley" }, city: "Lyon" },
    { club: { id: secondId, name: "Volley" }, city: "Niort" },
  ],
};

export const clubDetail: ClubDetailResponse = {
  club: { id: secondId, name: "Volley Niort" },
  contacts: {},
  seasons: [],
};

export const teamResults: TeamSearchResponse = {
  teams: [
    {
      team: { id: firstId, name: "Volley des Rives" },
      club: { id: secondId, name: "Club public" },
      season,
      classification: { format: "6x6", gender: "female" },
      professional: false,
    },
  ],
};

export const poolResults: PoolSearchResponse = {
  pools: [
    {
      pool: { id: firstId, name: "Poule A" },
      season,
      classification: {},
      competitionName: "Championnat public",
      phaseName: "Phase finale",
    },
  ],
};
