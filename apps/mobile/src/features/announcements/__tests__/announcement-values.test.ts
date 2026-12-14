import { File } from "expo-file-system";
import { draftBody, publicationBody } from "../api/announcement-body";
import { announcementValues } from "../forms/announcement-values";
import { announcementSchema } from "../schemas/announcement-schema";
import { actualPeriod, publicationDays } from "../calendar";

jest.mock(
  "expo-file-system",
  () =>
    jest.requireActual("@/features/support/test-support/native-images")
      .nativeFileSystem,
);

const today = "2026-06-10";
const scheduled = [
  {
    id: "next",
    label: "Stage",
    startsAt: "2026-06-12T22:00:00Z",
    endsAt: "2026-06-13T22:00:00Z",
  },
];
const overview = { today, hasDraft: false, scheduled };
const values = {
  ...announcementValues(undefined, today),
  text: "Programme",
  endDate: "12/06/2026",
};

it("allows partial drafts but requires complete, applicable wording, dates and links to publish", () => {
  const draft = announcementSchema(overview, false);
  const publish = announcementSchema(overview, true);
  const incomplete = { ...values, text: " ", url: "http://", endDate: "" };
  expect(draft.safeParse(incomplete).success).toBe(true);
  expect(
    publish.safeParse(incomplete).error?.issues.map((issue) => issue.path),
  ).toEqual([["text"], ["url"], ["endDate"]]);
  expect(
    publish.safeParse({ ...values, url: "https://stage.example.invalid" })
      .success,
  ).toBe(true);
  const withUser = { ...values, url: "https://operator@stage.example.invalid" };
  expect(draft.safeParse(withUser).success).toBe(true);
  expect(publish.safeParse(withUser).error?.issues[0].path).toEqual(["url"]);
  expect(
    publish.safeParse({
      ...values,
      wordingMode: "per-image",
      images: [{ text: "1" }, { text: "" }],
    }).error?.issues[0].path,
  ).toEqual(["images", 1, "text"]);
  for (const endDate of ["09/06/2026", "31/06/2026", "12/06"]) {
    expect(publish.safeParse({ ...values, endDate }).success).toBe(false);
  }
});

it("checks inclusive future dates before today's replacement and accepts adjacent periods", () => {
  const publish = announcementSchema(
    {
      ...overview,
      active: {
        ...scheduled[0],
        startsAt: "2026-06-09T22:00:00Z",
        endsAt: "2026-06-11T22:00:00Z",
        message: { wordingMode: "shared", images: [], text: "Ouverture" },
        totals: { automaticDisplays: 0, voluntaryOpenings: 0, linkClicks: 0 },
      },
    },
    true,
  );
  expect(publish.safeParse(values).success).toBe(true);
  expect(
    publish.safeParse({ ...values, endDate: "13/06/2026" }).error?.issues[0]
      .message,
  ).toContain("Stage");
  expect(
    publish.safeParse({ ...values, startDate: "11/06/2026" }).success,
  ).toBe(false);
  expect(
    publish.safeParse({
      ...values,
      startDate: "14/06/2026",
      endDate: "14/06/2026",
    }).success,
  ).toBe(true);
});

it.each([
  ["2026-03-28T23:00:00Z", "2026-03-29T22:00:00Z", "2026-03-29"],
  ["2026-10-24T22:00:00Z", "2026-10-25T23:00:00Z", "2026-10-25"],
])(
  "shows the inclusive Paris day across a clock change at %s",
  (startsAt, endsAt, day) => {
    expect(publicationDays({ startsAt, endsAt })).toEqual({
      startDate: day,
      endDate: day,
    });
  },
);

it.each([
  ["2026-03-29", "de 01:50 UTC+1 à 03:10 UTC+2"],
  ["2026-10-25", "de 02:50 UTC+2 à 02:10 UTC+1"],
])(
  "distinguishes Paris offsets when the clock changes on %s",
  (day, period) => {
    expect(
      actualPeriod({
        startsAt: `${day}T00:50:00Z`,
        endsAt: `${day}T01:10:00Z`,
      }),
    ).toContain(period);
  },
);

it("keeps retained IDs in position and sends only new files in the chosen order", () => {
  const file = new File("file:///one.jpg");
  const other = new File("file:///two.jpg");
  const image = {
    id: "retained",
    url: "/private",
    width: 800,
    height: 400,
    text: "Légende",
  };
  const draft = announcementValues(
    { message: { wordingMode: "shared", images: [image] } },
    today,
  );
  const body = draftBody({
    ...draft,
    images: [{ ...image, file }, image, { ...image, file: other }],
  });
  expect(body.metadata.message.images).toEqual([
    { text: "Légende" },
    { retainedImageId: "retained", text: "Légende" },
    { text: "Légende" },
  ]);
  expect(body.images).toEqual([file, other]);
  expect(body.metadata.startDate).toBeUndefined();
});

it("preserves draft links and serializes an international host only on publication", () => {
  const draft = { ...values, url: "https://équipe.example/" };
  expect(draftBody(draft).metadata.message.url).toBe(draft.url);
  expect(
    publicationBody(announcementSchema(overview, true).parse(draft)).metadata
      .message.url,
  ).toBe("https://xn--quipe-9ra.example/");
  const url = "https://Club.example:443/été?token=a%2Bb";
  expect(publicationBody({ ...draft, url }).metadata.message.url).toBe(url);
});

it("keeps both modes in a draft but publishes only the visible wording", () => {
  const draft = {
    ...values,
    images: ["first", "second"].map((id) => ({
      id,
      url: "/" + id,
      width: 800,
      height: 400,
      text: "Légende",
    })),
  };
  expect(draftBody(draft).metadata.message.images[0].text).toBe("Légende");
  expect(
    publicationBody(draft).metadata.message.images[0].text,
  ).toBeUndefined();
  const individual = publicationBody({ ...draft, wordingMode: "per-image" })
    .metadata.message;
  expect(individual.text).toBeUndefined();
  expect(individual.images[0].text).toBe("Légende");
});
