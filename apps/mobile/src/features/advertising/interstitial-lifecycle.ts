import * as Sentry from "@sentry/react-native";
import { AdEventType, InterstitialAd } from "react-native-google-mobile-ads";

const SPORTING_NAVIGATIONS_PER_AD = 10;
const AD_MAX_AGE_MS = 60 * 60 * 1000;

type Preparation = {
  ad: InterstitialAd;
  expiresAt: number | null;
  destination?: { open: () => void; isCurrent: () => boolean };
};

/** The first interstitial or automatic announcement starts the interval for this run. */
export function createInterstitialLifecycle({
  adUnitId,
  isFree,
  canLoad,
  onPresentationChange,
}: {
  adUnitId?: string;
  isFree: () => boolean;
  canLoad: () => boolean;
  onPresentationChange: (presenting: boolean) => void;
}) {
  let navigationCount: number | null = null;
  let prepared: Preparation | null = null;

  function startInterval() {
    navigationCount ??= 0;
  }

  function remove(entry: Preparation) {
    prepared = null;
    entry.ad.destroy();
  }

  function invalidate() {
    // A presentation already handed to the SDK still owns its dismissal.
    if (prepared && !prepared.destination) {
      remove(prepared);
    }
  }

  function finish(entry: Preparation, failure?: string) {
    if (prepared !== entry) {
      return;
    }
    const destination = entry.destination;
    if (
      failure !== undefined &&
      (destination ||
        (failure !== "no-fill" && failure !== "mediation-no-fill"))
    ) {
      Sentry.captureException(
        new Error(
          destination ? "Interstitial show failed" : "Interstitial load failed",
        ),
      );
    }
    remove(entry);
    if (destination) {
      onPresentationChange(false);
    }
    if (destination?.isCurrent()) {
      destination.open();
    }
    if (failure === undefined) {
      preload();
    }
  }

  function preload() {
    if (!isFree() || !canLoad()) {
      invalidate();
      return;
    }
    if (!adUnitId || prepared) {
      return;
    }
    try {
      const entry: Preparation = {
        ad: InterstitialAd.createForAdRequest(adUnitId),
        expiresAt: null,
      };
      prepared = entry;
      entry.ad.addAdEventListener(AdEventType.LOADED, () => {
        entry.expiresAt = Date.now() + AD_MAX_AGE_MS;
      });
      entry.ad.addAdEventListener(AdEventType.OPENED, () => {
        if (prepared === entry && entry.destination) {
          startInterval();
        }
      });
      entry.ad.addAdEventListener(AdEventType.CLOSED, () => finish(entry));
      entry.ad.addAdEventListener(AdEventType.ERROR, (error) =>
        finish(entry, error?.reason ?? "unknown"),
      );
      entry.ad.load();
    } catch {
      invalidate();
      Sentry.captureException(new Error("Interstitial load failed"));
    }
  }

  async function present(entry: Preparation) {
    try {
      await entry.ad.show();
    } catch {
      finish(entry, "show rejected");
    }
  }

  function openDestination(open: () => void, isCurrent: () => boolean) {
    if (!isCurrent() || prepared?.destination?.isCurrent()) {
      return;
    }
    if (!adUnitId || !isFree()) {
      invalidate();
      open();
      return;
    }
    if (navigationCount !== null) {
      navigationCount = (navigationCount + 1) % SPORTING_NAVIGATIONS_PER_AD;
    }
    const isAdOpportunity = (navigationCount ?? 0) === 0;
    if (
      prepared &&
      !prepared.destination &&
      (!canLoad() ||
        (prepared.expiresAt !== null && Date.now() >= prepared.expiresAt))
    ) {
      invalidate();
    }
    if (
      isAdOpportunity &&
      prepared?.expiresAt != null &&
      !prepared.destination
    ) {
      prepared.destination = { open, isCurrent };
      onPresentationChange(true);
      void present(prepared);
      return;
    }
    open();
    preload();
  }

  return {
    startInterval,
    openDestination,
    preload,
    invalidate,
    dispose() {
      if (prepared) {
        remove(prepared);
      }
    },
  };
}
