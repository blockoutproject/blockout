import type { ImperativeRouter } from "expo-router";

/** Opens Home directly while the unqualified root remains the launch-only session redirect. */
export const homeHref = "/(ordinary)/(tabs)/(home)/(personal)";

/** Only explicit Back may fall back to Home when the entire navigation history is empty. */
export function backOrHome(
  router: Pick<ImperativeRouter, "canGoBack" | "back" | "replace">,
) {
  if (router.canGoBack()) {
    router.back();
  } else {
    router.replace(homeHref);
  }
}
