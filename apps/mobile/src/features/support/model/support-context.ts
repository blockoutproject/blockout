import { z } from "zod";
import {
  SupportTargetTypeEnum,
  type SupportContextRequest,
} from "../../../../.generated/schemas/index.zod";

/** Only facts from the current visit can be offered to support. */
export interface SupportOrigin {
  screen?: unknown;
  targetType?: unknown;
  targetId?: unknown;
  action?: "document" | "link" | "edit";
  failureStage?: unknown;
  failureReason?: unknown;
}

const screens = {
  home: "Accueil",
  search: "Recherche",
  "collection-bilan": "Bilan",
  "pool-mapping": "Mapping des poules",
  profile: "Profil",
  edit: "Modifier le profil",
  erase: "Supprimer le compte",
  notifications: "Notifications",
  "sign-in": "Connexion",
  onboarding: "Découverte",
  club: "Club",
  team: "Équipe",
  pool: "Poule",
  match: "Match",
  division: "Division",
  pro: "Pro",
  administration: "Administration",
  announcements: "Annonces",
  collection: "Collecte",
  "stream-links": "Modération des liens",
  maintenance: "Maintenance",
  "application-versions": "Versions de l’application",
  "settings-preview": "Aperçu de la configuration",
};

/** Expo's focused pathname excludes query data. Recognize only known screens and route identities. */
export function screenOrigin(
  pathname: string,
  active?: SupportOrigin,
): SupportOrigin {
  const [, page, id, kind, targetId] = pathname.split("/");
  switch (page) {
    case "":
    case "season":
      return { screen: "home" };
    case "clubs":
    case "teams":
    case "pools":
    case "matches": {
      const screen = page === "matches" ? "match" : page.slice(0, -1);
      if (
        screen === "match" &&
        active?.screen === "match" &&
        active.targetId === id &&
        active.action === "link"
      ) {
        return active;
      }
      return { screen, targetType: screen, targetId: id };
    }
    case "match-document":
      return active?.action === "document" ? active : { screen: "match" };
    case "club-season":
      return active?.screen === "club" ? active : { screen: "club" };
    case "profile":
      return { screen: id === "edit" || id === "erase" ? id : "profile" };
    case "sign-in-invitation":
      return { screen: "sign-in" };
    case "search":
    case "notifications":
    case "onboarding":
    case "sign-in":
      return { screen: page };
    case "collection":
      return {
        screen: pathname.includes("/bilan") ? "collection-bilan" : "collection",
      };
    case "administration":
      switch (id) {
        case "presentation":
        case "classification":
          if (kind === "pack") {
            return { screen: "pool-mapping" };
          }
          return { screen: kind, targetType: kind, targetId, action: "edit" };
        case "divisions":
          return {
            screen: "division",
            targetType: "division",
            targetId: kind,
            action: "edit",
          };
        case "mapping":
          return { screen: "pool-mapping" };
        case "announcements":
        case "maintenance":
        case "application-versions":
        case "settings-preview":
          return { screen: id };
        case "stream-links":
          if (kind === "reports" && active?.screen === "stream-links") {
            return active;
          }
          return {
            screen: "stream-links",
            targetType: "match",
            targetId: kind,
          };
        default:
          return { screen: "administration" };
      }
    default:
      return {};
  }
}

/** A target must belong to this screen, even for an unavailable sporting resource. */
export function supportContext(origin: SupportOrigin): SupportContextRequest {
  const { screen, failureStage, failureReason } = origin;
  if (typeof screen !== "string" || !Object.hasOwn(screens, screen)) {
    return {};
  }
  const context: SupportContextRequest = {
    screen: screens[screen as keyof typeof screens],
  };
  const type = SupportTargetTypeEnum.safeParse(origin.targetType);
  const id = z.uuid().safeParse(origin.targetId);
  if (
    type.success &&
    id.success &&
    type.data === (screen === "stream-links" ? "match" : screen)
  ) {
    context.target = { type: type.data, id: id.data };
    context.action =
      origin.action === "document"
        ? "Ouverture du document"
        : origin.action === "link"
          ? "Ouverture du lien"
          : origin.action === "edit"
            ? "Modification de la cible"
            : "Consultation de la cible";
  }
  if (
    screen === "sign-in" &&
    (failureStage === "authentication" ||
      failureStage === "account-establishment")
  ) {
    context.action = "Connexion";
    context.signInFailure = {
      method: "hosted",
      stage: failureStage,
      ...(failureReason === "cancelled" || failureReason === "unavailable"
        ? { reason: failureReason }
        : {}),
    };
  }
  return context;
}
