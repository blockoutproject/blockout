import { z } from "zod";
import {
  SupportTargetTypeEnum,
  type SupportContextRequest,
} from "../../../../.generated/schemas/index.zod";

export const supportScreens = {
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
  contribution: "Lien de diffusion",
  administration: "Administration",
  announcements: "Annonces",
  collection: "Collecte",
  "stream-links": "Modération des liens",
  maintenance: "Maintenance",
  "application-versions": "Versions de l’application",
  "settings-preview": "Aperçu de la configuration",
};

const actions = {
  document: "Ouverture du document",
  link: "Ouverture du lien",
  edit: "Modification de la cible",
  contribution: "Proposition du lien",
  contributions: "Consultation des liens",
  "report-contribution": "Signalement du lien",
};

/** Only facts from the current visit can be offered to support. */
export interface SupportOrigin {
  screen?: keyof typeof supportScreens;
  targetId?: string;
  action?: keyof typeof actions;
  failureStage?: "authentication" | "account-establishment";
  failureReason?: "cancelled" | "unavailable";
}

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
      return { screen: "club", targetId: id };
    case "teams":
      return { screen: "team", targetId: id };
    case "pools":
      return { screen: "pool", targetId: id };
    case "matches":
      if (
        kind === "contribution" ||
        kind === "contributions" ||
        kind === "report-contribution"
      ) {
        return { screen: "contribution", targetId: id, action: kind };
      }
      if (
        active?.screen === "match" &&
        active.targetId === id &&
        active.action === "link"
      ) {
        return active;
      }
      return { screen: "match", targetId: id };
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
          return kind === "club" ||
            kind === "team" ||
            kind === "pool" ||
            kind === "division"
            ? { screen: kind, targetId, action: "edit" }
            : { screen: "administration" };
        case "classification":
          if (kind === "pack") {
            return { screen: "pool-mapping" };
          }
          return kind === "pool"
            ? { screen: kind, targetId, action: "edit" }
            : { screen: "administration" };
        case "divisions":
          return {
            screen: "division",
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
  const { screen, action, failureStage, failureReason } = origin;
  if (!screen) {
    return {};
  }
  const context: SupportContextRequest = { screen: supportScreens[screen] };
  const type = SupportTargetTypeEnum.safeParse(
    screen === "stream-links" || screen === "contribution" ? "match" : screen,
  );
  const id = z.uuid().safeParse(origin.targetId);
  if (type.success && id.success) {
    context.target = { type: type.data, id: id.data };
    context.action = action ? actions[action] : "Consultation de la cible";
  }
  if (screen === "sign-in" && failureStage) {
    context.action = "Connexion";
    context.signInFailure = {
      method: "hosted",
      stage: failureStage,
      reason: failureReason,
    };
  }
  return context;
}
