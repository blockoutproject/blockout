import {
  changeAnnouncement,
  getAnnouncementImage,
  getAnnouncementOverview,
  getCurrentAnnouncement,
  getOperatorAnnouncementImage,
  publishAnnouncement,
  recordAnnouncementEvent,
  saveAnnouncementDraft,
} from "../../../../.generated/mobile";

const id = "00000000-0000-4000-8000-000000000001";
const imageId = "00000000-0000-4000-8000-000000000002";
const endsAt = "2027-06-08T22:00:00Z";
const message = {
  wordingMode: "shared" as const,
  title: "Synthetic",
  images: [],
};
const apiUrl = "https://api.example.invalid";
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
  process.env.EXPO_PUBLIC_API_URL = apiUrl;
  mockFetch.mockReset();
});
afterEach(() => {
  if (originalApiUrl === undefined) {
    delete process.env.EXPO_PUBLIC_API_URL;
  } else {
    process.env.EXPO_PUBLIC_API_URL = originalApiUrl;
  }
});

it("distinguishes confirmed absence from malformed content", async () => {
  // Given
  const announcement = { id, endsAt, message };
  mockFetch
    .mockResolvedValueOnce(Response.json({}))
    .mockResolvedValueOnce(Response.json({ announcement, future: true }))
    .mockResolvedValueOnce(Response.json({ announcement: { id, message } }));

  // When / Then
  await expect(getCurrentAnnouncement()).resolves.toEqual({});
  const current = await getCurrentAnnouncement();
  expect(current.announcement).toEqual(announcement);
  await expect(getCurrentAnnouncement()).rejects.toMatchObject({
    kind: "schema",
  });
});

it.each([
  { url: "https://example.invalid" },
  { actionLabel: "Fermer" },
  { url: "https://example.invalid", actionLabel: "En savoir plus" },
])("preserves the supplied button fields for %j", async (button) => {
  const snapshot = { ...message, ...button };
  mockFetch.mockResolvedValue(
    Response.json({ announcement: { id, endsAt, message: snapshot } }),
  );

  const current = await getCurrentAnnouncement();

  expect(current.announcement?.message).toEqual(snapshot);
});

it("requires the live totals in the private overview", async () => {
  // Given
  const overview = { today: "2027-06-07", hasDraft: false, scheduled: [] };
  const active = { id, startsAt: "2027-06-06T22:00:00Z", endsAt, message };
  const totals = { automaticDisplays: 2, voluntaryOpenings: 1, linkClicks: 0 };
  mockFetch
    .mockResolvedValueOnce(
      Response.json({ ...overview, active: { ...active, totals } }),
    )
    .mockResolvedValueOnce(Response.json({ ...overview, active }));

  // When / Then
  await expect(getAnnouncementOverview()).resolves.toMatchObject({
    active: { totals },
  });
  await expect(getAnnouncementOverview()).rejects.toMatchObject({
    kind: "schema",
  });
});

it("accepts scheduled summaries with or without a private cover and validates its dimensions", async () => {
  const overview = { today: "2027-06-05", hasDraft: false };
  const next = { id, label: "Stage", startsAt: "2027-06-06T22:00:00Z", endsAt };
  const cover = {
    id: imageId,
    url: `/administration/announcements/images/${imageId}`,
    width: 200,
    height: 300,
  };
  mockFetch
    .mockResolvedValueOnce(Response.json({ ...overview, scheduled: [next] }))
    .mockResolvedValueOnce(
      Response.json({ ...overview, scheduled: [{ ...next, cover }] }),
    )
    .mockResolvedValueOnce(
      Response.json({
        ...overview,
        scheduled: [{ ...next, cover: { ...cover, width: 0 } }],
      }),
    );

  await expect(getAnnouncementOverview()).resolves.toMatchObject({
    scheduled: [next],
  });
  await expect(getAnnouncementOverview()).resolves.toMatchObject({
    scheduled: [{ ...next, cover }],
  });
  await expect(getAnnouncementOverview()).rejects.toMatchObject({
    kind: "schema",
  });
});

it("sends the confirmed JSON and ordered new files for each editorial write", async () => {
  // Given
  const images = ["first", "second"].map(
    (part) => new Blob([part], { type: "image/png" }),
  );
  const draft = {
    message: { wordingMode: "per-image" as const, images: [{}, {}] },
  };
  const titles = [{ title: "First" }, { title: "Second", text: "Details" }];
  const publish = {
    message: { ...draft.message, images: titles, actionLabel: "Compris" },
    startDate: "2027-06-07",
    endDate: "2027-06-08",
  };
  const edit = {
    ...publish,
    expectedStage: "scheduled" as const,
    message: { ...publish.message, url: "https://example.invalid" },
  };
  const savedImages = [imageId, "00000000-0000-4000-8000-000000000003"].map(
    (id) => ({
      id,
      url: `/administration/announcements/images/${id}`,
      width: 800,
      height: 600,
    }),
  );
  const acceptedMessage = {
    ...publish.message,
    images: savedImages.map((image, index) => ({ ...image, ...titles[index] })),
  };
  const publication = {
    id,
    stage: "scheduled",
    startsAt: "2027-06-06T22:00:00Z",
    endsAt,
    message: acceptedMessage,
  };
  mockFetch
    .mockResolvedValueOnce(
      Response.json({ message: { ...draft.message, images: savedImages } }),
    )
    .mockResolvedValueOnce(Response.json(publication, { status: 201 }))
    .mockResolvedValueOnce(
      Response.json({
        ...publication,
        message: { ...acceptedMessage, url: edit.message.url },
      }),
    );

  // When
  const saved = await saveAnnouncementDraft({ metadata: draft, images });
  const created = await publishAnnouncement({ metadata: publish, images });
  const updated = await changeAnnouncement(id, { metadata: edit, images });

  // Then
  expect(saved.message).toEqual({ ...draft.message, images: savedImages });
  expect(created.message).toEqual(acceptedMessage);
  expect(updated.message).toEqual({
    ...acceptedMessage,
    url: edit.message.url,
  });
  for (const [index, metadata] of [draft, publish, edit].entries()) {
    const [, request] = mockFetch.mock.calls[index];
    expect(new Headers(request?.headers).has("Content-Type")).toBe(false);
    const form = request?.body as FormData;
    const json = form.get("metadata") as Blob;
    expect(json.type).toBe("application/json");
    expect(JSON.parse(await json.text())).toEqual(metadata);
    const files = form.getAll("images") as Blob[];
    expect(await Promise.all(files.map((file) => file.text()))).toEqual([
      "first",
      "second",
    ]);
  }
});

it("loads public and operator image blobs from their respective routes", async () => {
  // Given
  mockFetch.mockImplementation(
    async () =>
      new Response("bytes", { headers: { "Content-Type": "image/png" } }),
  );

  // When
  const visible = await getAnnouncementImage(id, imageId);
  const privateImage = await getOperatorAnnouncementImage(imageId);

  // Then
  expect(visible).toBeInstanceOf(Blob);
  expect(privateImage).toBeInstanceOf(Blob);
  expect(mockFetch.mock.calls.map(([url]) => url)).toEqual([
    `${apiUrl}/announcements/${id}/images/${imageId}`,
    `${apiUrl}/administration/announcements/images/${imageId}`,
  ]);
});

it("sends only an event kind and expects no representation", async () => {
  // Given
  mockFetch.mockResolvedValue(new Response(null, { status: 204 }));

  // When
  await recordAnnouncementEvent(id, { kind: "link-click" });

  // Then
  expect(mockFetch).toHaveBeenCalledWith(
    `${apiUrl}/announcements/${id}/events`,
    expect.objectContaining({ method: "POST", body: '{"kind":"link-click"}' }),
  );
});
