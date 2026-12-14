import * as Sentry from "@sentry/react-native";
import Purchases, { type PurchasesOffering } from "react-native-purchases";
import type { ProState } from "./pro-state";

/** Keeps the existing banner visible for guests and free accounts with a settled operation. */
export function canShowProOffer(state: ProState): boolean {
  return (
    state.status === "guest" ||
    (state.status === "inactive" &&
      ["idle", "cancelled", "failed", "completed", "restored"].includes(
        state.operation,
      ))
  );
}

async function readConfiguredOffering(
  offeringId: string,
): Promise<PurchasesOffering | null> {
  if (!offeringId) {
    return null;
  }
  const offerings = await Purchases.getOfferings();
  const offering = offerings.all[offeringId];
  return offering?.availablePackages.length ? offering : null;
}

/** Reads only the explicit deployment offering; absence and transport failure remain distinct. */
export async function loadProOffering(
  offeringId: string,
): Promise<PurchasesOffering | null> {
  try {
    return await readConfiguredOffering(offeringId);
  } catch {
    Sentry.captureException(new Error("Pro offering unavailable"), {
      tags: { feature: "pro", operation: "offering", outcome: "failed" },
    });
    throw new Error("Pro offering unavailable");
  }
}

/** A passive banner read leaves the benefit caption in place when the SDK price is unavailable. */
export async function loadProBannerPrice(
  offeringId: string,
): Promise<string | null> {
  try {
    const offering = await readConfiguredOffering(offeringId);
    return offering?.monthly?.product.priceString || null;
  } catch {
    return null;
  }
}
