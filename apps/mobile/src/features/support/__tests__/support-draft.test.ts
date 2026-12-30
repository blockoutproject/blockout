import { supportSchema, type SupportValues } from "../schemas/support-schema";
import { supportValues } from "../forms/support-values";
import { toSupportRequest } from "../api/support-request";
import { supportContext, routeOrigin } from "../model/support-context";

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

const id = "00000000-0000-4000-8000-000000000298";

it.each(["match", "club", "team", "pool", "division"] as const)(
  "derives the attempted %s identity from the screen even on read failure",
  (screen) => {
    const origin = {
      screen,
      targetType: "team",
      targetId: id,
      error: "private",
    };
    expect(supportContext(origin)).toEqual({
      screen: expect.any(String),
      action: "Consultation de la cible",
      target: { type: screen, id },
    });
    expect(
      supportContext({ ...origin, targetId: "invalid" }).target,
    ).toBeUndefined();
  },
);

it.each([
  ["document", "Ouverture du document"],
  ["stream", "Ouverture du lien de diffusion"],
] as const)(
  "identifies the failed %s action without a URL or payload",
  (action, label) => {
    const origin = {
      screen: "match",
      targetId: id,
      action,
      url: "https://example.invalid",
      bytes: "private",
    } as const;
    expect(supportContext(origin)).toEqual({
      screen: "Match",
      action: label,
      target: { type: "match", id },
    });
  },
);

it.each([
  ["contribution", "Proposition de lien"],
  ["contributions", "Gestion des liens"],
  ["report-contribution", "Signalement de lien"],
] as const)("uses the match for %s and omits the version", (path, action) => {
  expect(supportContext(routeOrigin(`/matches/${id}/${path}`))).toEqual({
    screen: "Match",
    action,
    target: { type: "match", id },
  });
});

it("limits Search, Following and general help to the current screen", () => {
  const extra = {
    targetId: id,
    action: "stream",
    query: "private",
    filter: "private",
    publication: id,
  } as const;
  expect(supportContext({ ...extra, screen: "search" })).toEqual({
    screen: "Recherche",
  });
  expect(supportContext(routeOrigin("/search/choice"))).toEqual({
    screen: "Recherche",
  });
  expect(supportContext(routeOrigin("/following"))).toEqual({
    screen: "Suivis",
  });
  expect(supportContext({ ...extra, screen: "collection-bilan" })).toEqual({
    screen: "Bilan",
  });
  const profile = supportContext({ ...extra, screen: "profile" });
  expect(profile).toEqual({ screen: "Profil" });
  expect(supportValues(profile).subject).toBe("");
  expect(supportContext({})).toEqual({});
});

it.each(["authentication", "account-establishment"] as const)(
  "retains only safe sign-in stage %s",
  (failureStage) => {
    const origin = {
      screen: "sign-in",
      failureStage,
      failureReason: "unavailable",
      error: "private",
    } as const;
    const context = supportContext(origin);
    expect(context.signInFailure).toEqual({
      method: "hosted",
      stage: failureStage,
      reason: "unavailable",
    });
    expect(supportValues(context).subject).toBe("account");
  },
);

it("limits administrative targets to the kinds handled by their editor", () => {
  expect(
    supportContext(routeOrigin(`/administration/classification/pack/${id}`)),
  ).toEqual({ screen: "Classification" });
  expect(
    supportContext(routeOrigin(`/administration/presentation/match/${id}`))
      .target,
  ).toBeUndefined();
  expect(
    supportContext(routeOrigin(`/administration/classification/pool/${id}`)),
  ).toMatchObject({ action: "Classification", target: { type: "pool", id } });
});

it.each(["follow", "unfollow"] as const)(
  "identifies the current %s action without an account declaration",
  (action) => {
    expect(supportContext({ screen: "team", targetId: id, action })).toEqual({
      screen: "Équipe",
      action: action === "follow" ? "Suivre" : "Ne plus suivre",
      target: { type: "team", id },
    });
  },
);
