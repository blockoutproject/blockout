import { supportSchema, type SupportValues } from "../schemas/support-schema";
import { supportValues } from "../forms/support-values";
import { toSupportRequest } from "../api/support-request";
import { supportContext, screenOrigin } from "../model/support-context";

/** Builds valid editing values independently of transport-only context metadata. */
function validSupportValues(): SupportValues {
  return {
    images: [],
    kind: "problem",
    subject: "",
    title: "Écran de démonstration 🏐",
    description: "Fixture synthétique : la deuxième ligne\nne s’affiche pas.",
    replyEmail: "support-fixture@example.invalid",
  };
}

it.each(["problem", "suggestion"])("accepts %s without a subject", (kind) => {
  // Given
  const draft = { ...validSupportValues(), kind, subject: "" };

  // When
  const request = toSupportRequest(supportSchema.parse(draft), {});

  // Then
  expect(request.kind).toBe(kind);
  expect(request).not.toHaveProperty("subject");
});

it.each(["title", "description", "replyEmail"])("refuses blank %s", (field) => {
  // Given
  const draft = {
    ...validSupportValues(),
    subject: "",
    [field]: " \n\u00a0 ",
  };

  // When
  const result = supportSchema.safeParse(draft);

  // Then
  expect(result.success).toBe(false);
});

it.each([
  ["title", 200],
  ["description", 10000],
] as const)(
  "enforces %s UTF-16 bounds without truncating",
  (field, maximum) => {
    // Given
    const exact = "🏐".repeat(maximum / 2);
    const draft = {
      ...validSupportValues(),
      subject: "",
      [field]: exact,
    };

    // When
    const accepted = supportSchema.parse(draft);
    const refused = supportSchema.safeParse({ ...draft, [field]: exact + "a" });

    // Then
    expect(accepted[field]).toBe(exact);
    expect(refused.success).toBe(false);
  },
);

it("trims only the outer title/contact whitespace and preserves explanation", () => {
  // Given
  const draft = {
    ...validSupportValues(),
    subject: "",
    title: " Titre ",
    description: " Ligne 1\nLigne 2 ",
    replyEmail: " contact@example.invalid ",
  };

  // When
  const request = toSupportRequest(supportSchema.parse(draft), {});

  // Then
  expect(request).toMatchObject({
    title: "Titre",
    description: draft.description,
    replyEmail: "contact@example.invalid",
  });
});

it.each([
  ["malformed", "incorrect"],
  ["oversized", "x".repeat(243) + "@example.invalid"],
])("refuses a %s reply contact", (_case, replyEmail) => {
  // Given
  const draft = { ...validSupportValues(), subject: "", replyEmail };

  // When
  const result = supportSchema.safeParse(draft);

  // Then
  expect(result.success).toBe(false);
});

it("accepts exactly 254 email code units and refuses 255", () => {
  // Given
  const replyEmail =
    "a".repeat(64) +
    "@" +
    "b".repeat(63) +
    "." +
    "c".repeat(63) +
    "." +
    "d".repeat(56) +
    ".test";
  const draft = { ...validSupportValues(), subject: "", replyEmail };

  // When
  const exact = supportSchema.safeParse(draft);
  const oversized = supportSchema.safeParse({
    ...draft,
    replyEmail: replyEmail.replace(".test", "d.test"),
  });

  // Then
  expect(replyEmail).toHaveLength(254);
  expect(exact.success).toBe(true);
  expect(oversized.success).toBe(false);
});

it("retains the attempted UUID after failed loading and omits unrelated payloads", () => {
  // Given
  const origin = {
    screen: "match",
    targetType: "match",
    targetId: "00000000-0000-4000-8000-000000000239",
    name: "Unknown",
    token: "secret",
    query: "private",
    accountId: "untrusted",
  };

  // When
  const context = supportContext(origin);

  // Then
  expect(context).toEqual({
    screen: "Match",
    action: "Consultation de la cible",
    target: { type: "match", id: origin.targetId },
  });
  expect(supportValues(context).subject).toBe("sporting-data");
});

it("drops obsolete announcement details from general support", () => {
  const targetId = "00000000-0000-4000-8000-000000000240";
  const origin = {
    screen: "announcement",
    targetType: "announcement",
    targetId,
  };

  expect(supportContext(origin)).toEqual({});
  expect(supportContext({ ...origin, screen: "home" })).toEqual({
    screen: "Accueil",
  });
  expect(supportContext({ ...origin, screen: "search" })).toEqual({
    screen: "Recherche",
  });
});

it("keeps the Bilan origin without transferring collection criteria", () => {
  const origin = {
    screen: "collection-bilan",
    provider: "ffvb",
    sourceId: "00000000-0000-4000-8000-000000000242",
    query: "Recherche opérateur",
  };

  expect(supportContext(origin)).toEqual({ screen: "Bilan" });
});

it("omits unknown routes and malformed targets", () => {
  // Given
  const origin = {
    screen: "/private?token=secret",
    targetType: "ticket",
    targetId: "invalid",
    failureReason: "provider payload",
  };

  // When
  const context = supportContext(origin);

  // Then
  expect(context).toEqual({});
});

it.each(["authentication", "account-establishment"])(
  "retains only safe sign-in stage %s",
  (failureStage) => {
    // Given
    const origin = {
      screen: "sign-in",
      failureStage,
      failureReason: "unavailable",
    };

    // When
    const context = supportContext(origin);

    // Then
    expect(context.signInFailure).toEqual({
      method: "hosted",
      stage: failureStage,
      reason: "unavailable",
    });
    expect(supportValues(context).subject).toBe("account");
  },
);

it("reports only Search even when the route carries a valid sporting UUID", () => {
  // Given
  const origin = {
    screen: "search",
    targetType: "club",
    targetId: "00000000-0000-4000-8000-000000000242",
    q: "private query",
    filters: { gender: "female" },
    error: "raw diagnostic",
  };

  // When
  const context = supportContext(origin);

  // Then
  expect(context).toEqual({ screen: "Recherche" });
});

it.each([
  ["link", "Ouverture du lien"],
  ["document", "Ouverture du document"],
] as const)(
  "identifies a failed Match %s without forwarding the URL or file",
  (action, label) => {
    // Given
    const id = "00000000-0000-4000-8000-000000000239";
    const origin = {
      ...screenOrigin(`/matches/${id}`),
      action,
      url: "file:///local.pdf",
    };

    // When
    const context = supportContext(origin);

    // Then
    expect(context).toEqual({
      screen: "Match",
      action: label,
      target: { type: "match", id },
    });
  },
);

it.each(["/search", "/search/filters", "/search/choice"])(
  "never identifies a Search choice on %s",
  (path) => {
    expect(supportContext(screenOrigin(path))).toEqual({ screen: "Recherche" });
  },
);

it.each([
  ["/club-season", "club", "club", "Club"],
  [
    "/administration/stream-links/reports",
    "stream-links",
    "match",
    "Modération des liens",
  ],
])(
  "keeps the active resource on %s and isolates it from Search",
  (path, screen, type, label) => {
    // Given
    const id = "00000000-0000-4000-8000-000000000240";
    const active = { screen, targetType: type, targetId: id };

    // When
    const context = supportContext(screenOrigin(path, active));

    // Then
    expect(context).toMatchObject({ screen: label, target: { type, id } });
    expect(supportContext(screenOrigin("/search", active))).toEqual({
      screen: "Recherche",
    });
  },
);

it("identifies pack classification without attaching an unsupported target", () => {
  const path =
    "/administration/classification/pack/00000000-0000-4000-8000-000000000240";
  expect(supportContext(screenOrigin(path))).toEqual({
    screen: "Mapping des poules",
  });
});
