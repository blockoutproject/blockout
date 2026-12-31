import { z } from "zod";
import {
  SupportTargetTypeEnum,
  type SupportContextRequest,
} from "../../../../.generated/schemas/index.zod";

const screens = {
  home: "Accueil",
  following: "Suivis",
  search: "Recherche",
  profile: "Profil",
  notifications: "Notifications",
  onboarding: "Découverte",
  "sign-in": "Connexion",
  club: "Club",
  team: "Équipe",
  pool: "Poule",
  match: "Match",
  division: "Division",
  season: "Saison",
  "club-season": "Saison du club",
  administration: "Administration",
  collection: "Collecte",
  "collection-bilan": "Bilan",
  "pool-mapping": "Mapping des poules",
  classification: "Classification",
  maintenance: "Maintenance",
  "application-versions": "Versions de l’application",
  announcements: "Gestion des annonces",
  "stream-links": "Liens de diffusion",
  divisions: "Divisions",
};
const actions = {
  season: "Sélection de la saison",
  document: "Ouverture du document",
  stream: "Ouverture du lien de diffusion",
  contribution: "Proposition de lien",
  contributions: "Gestion des liens",
  "report-contribution": "Signalement de lien",
  moderation: "Modération de lien",
  follow: "Suivre",
  unfollow: "Ne plus suivre",
  edit: "Modification",
  erase: "Suppression du compte",
  preview: "Aperçu",
  classification: "Classification",
};

/** Only app-owned facts. No query parameters or navigation state are carried into support. */
export interface SupportOrigin {
  screen?: keyof typeof screens;
  targetId?: string;
  action?: keyof typeof actions;
  failureStage?: "authentication" | "account-establishment";
  failureReason?: "cancelled" | "unavailable";
}

/** Match focused paths, including failed reads, without requesting extra resource data. */
export function routeOrigin(pathname: string): SupportOrigin {
  const [, root, item, detail, id] = pathname.split("/");
  switch (root) {
    case "":
      return { screen: "home" };
    case "onboarding":
    case "following":
    case "search":
    case "notifications":
    case "season":
    case "club-season":
      return { screen: root };
    case "sign-in":
    case "sign-in-invitation":
      return { screen: "sign-in" };
    case "profile":
      return {
        screen: "profile",
        action: item === "edit" || item === "erase" ? item : undefined,
      };
    case "clubs":
      return { screen: "club", targetId: item };
    case "pools":
      return { screen: "pool", targetId: item };
    case "teams":
      return { screen: "team", targetId: item };
    case "matches":
      return {
        screen: "match",
        targetId: item,
        action:
          detail === "contribution" ||
          detail === "contributions" ||
          detail === "report-contribution"
            ? detail
            : undefined,
      };
    case "collection":
      return {
        screen: pathname.endsWith("/bilan") ? "collection-bilan" : "collection",
      };
    case "administration":
      switch (item) {
        case "maintenance":
        case "application-versions":
          return { screen: item, action: "edit" };
        case "mapping":
          return { screen: "pool-mapping" };
        case "announcements":
          return {
            screen: item,
            action: detail === "editor" ? "edit" : undefined,
          };
        case "stream-links":
          return z.uuid().safeParse(detail).success
            ? { screen: "match", targetId: detail, action: "moderation" }
            : { screen: item };
        case "divisions":
          return z.uuid().safeParse(detail).success
            ? { screen: "division", targetId: detail, action: "edit" }
            : { screen: item };
        case "classification":
          return detail === "pool"
            ? { screen: "pool", targetId: id, action: "classification" }
            : { screen: "classification" };
        case "presentation":
          if (
            detail === "club" ||
            detail === "team" ||
            detail === "pool" ||
            detail === "division"
          ) {
            return { screen: detail, targetId: id, action: "edit" };
          }
      }
      return { screen: "administration" };
    default:
      return {};
  }
}

/** Derive target type from the screen, never a separate declaration. Search has no contextual fields. */
export function supportContext(origin: SupportOrigin): SupportContextRequest {
  if (!origin.screen) {
    return {};
  }
  const context: SupportContextRequest = { screen: screens[origin.screen] };
  if (origin.screen === "search") {
    return context;
  }
  const type = SupportTargetTypeEnum.safeParse(origin.screen);
  const id = z.uuid().safeParse(origin.targetId);
  if (type.success && id.success) {
    context.target = { type: type.data, id: id.data };
    context.action = "Consultation de la cible";
  }
  if (
    origin.action &&
    (type.success ||
      origin.action === "season" ||
      origin.action === "edit" ||
      origin.action === "erase" ||
      origin.action === "preview")
  ) {
    context.action = actions[origin.action];
  }
  if (origin.screen === "sign-in" && origin.failureStage) {
    context.action = "Connexion";
    context.signInFailure = {
      method: "hosted",
      stage: origin.failureStage,
      reason: origin.failureReason,
    };
  }
  return context;
}
