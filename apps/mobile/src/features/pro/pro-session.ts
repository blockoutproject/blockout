import AsyncStorage from "@react-native-async-storage/async-storage";
import * as Sentry from "@sentry/react-native";
import Constants from "expo-constants";
import { randomUUID } from "expo-crypto";
import { Platform } from "react-native";
import Purchases from "react-native-purchases";
import type { CustomerInfo } from "react-native-purchases";
import type { SessionSnapshot } from "@/features/accounts";
import { type ProOperation, type ProSessionState } from "./pro-state";
import { verifiedProOperation } from "./pro-operations";

const catalogIdentityKey = "blockout:pro-catalog-identity";

/** Records bounded context only; raw SDK errors never enter the diagnostic pipeline. */
function diagnose(
  operation: "association" | "read" | "operation",
  outcome: "failed" | "pending",
) {
  Sentry.captureException(new Error("Pro verification"), {
    tags: { feature: "pro", operation, outcome },
  });
}

/** Compares F05 attribution, using the native principal and established business UUID. */
function sameSession(
  left: SessionSnapshot | null,
  right: SessionSnapshot | null,
) {
  return (
    left?.subject === right?.subject && left?.accountId === right?.accountId
  );
}

function nativePurchasesKey(): string | null {
  const config = Constants.expoConfig?.extra?.revenueCat;
  const apiKey: unknown =
    Platform.OS === "ios" ? config?.iosApiKey : config?.androidApiKey;
  return typeof apiKey === "string" && apiKey ? apiKey : null;
}

async function configurePurchases(appUserID: string) {
  const apiKey = nativePurchasesKey();
  if (!apiKey) {
    throw new Error("Pro is not configured");
  }
  // The SDK's default handler forwards raw provider strings to the console.
  Purchases.setLogHandler(() => {});
  Purchases.configure({ apiKey, appUserID });
  if (!(await Purchases.isConfigured())) {
    throw new Error("Pro setup unavailable");
  }
}

/** Supplies an explicit non-account ID so SDK startup cannot restore a previous business UUID. */
async function catalogIdentity() {
  const stored = await AsyncStorage.getItem(catalogIdentityKey);
  if (stored) {
    return stored;
  }
  const id = `pro-catalog-${randomUUID()}`;
  await AsyncStorage.setItem(catalogIdentityKey, id);
  return id;
}

/** Retains an already safe guest identity while preserving the native logout for accounts. */
async function detachNativeAccount(keepCatalog: boolean) {
  if (await Purchases.isAnonymous()) {
    return;
  }
  if (keepCatalog) {
    const stored = await AsyncStorage.getItem(catalogIdentityKey);
    if (stored && (await Purchases.getAppUserID()) === stored) {
      return;
    }
  }
  await Purchases.logOut();
}

/**
 * Owns sequential native identity mutations and principal-attributed reads in memory.
 * Target changes clear presentation synchronously. Failed current associations require retry;
 * obsolete mutations settle before the latest target runs. This never awaits F05 logout.
 */
export function createProSession() {
  let target: SessionSnapshot | null = null;
  let identityInFlight: Promise<void> | null = null;
  let guestCatalog: "idle" | "requested" | "ready" = "idle";
  // A new target or supplied CustomerInfo retires the previous read.
  let latestRead: symbol | null = null;
  let evidence: ProSessionState | null = null;
  const listeners = new Set<() => void>();

  /** Keeps the snapshot stable until its attributed evidence changes. */
  function publish(next: ProSessionState | null) {
    if (
      evidence?.session === next?.session &&
      evidence?.association === next?.association &&
      evidence?.customerInfo === next?.customerInfo &&
      evidence?.operation === next?.operation
    ) {
      return;
    }
    evidence = next;
    listeners.forEach((listener) => listener());
  }

  function associatedEvidence(session: SessionSnapshot) {
    if (
      sameSession(target, session) &&
      evidence?.association === "associated"
    ) {
      return evidence;
    }
    return null;
  }

  /** Publishes current rights after an attributed read and retains them on SDK failure. */
  async function refresh(session: SessionSnapshot) {
    if (!associatedEvidence(session)) {
      return;
    }
    const request = Symbol();
    latestRead = request;
    let customerInfo: CustomerInfo;
    try {
      customerInfo = await Purchases.getCustomerInfo();
    } catch {
      diagnose("read", "failed");
      return;
    }
    const current = associatedEvidence(session);
    if (latestRead !== request || !current) {
      return;
    }
    publish({
      ...current,
      customerInfo,
      operation: verifiedProOperation(current.operation, customerInfo),
    });
  }

  /** Configures or logs in exactly one captured account, publishing rights only while that target remains current. */
  async function associateAccount(
    desired: SessionSnapshot,
    configured: boolean,
    accountId: string,
  ) {
    let customerInfo: CustomerInfo | null = null;
    if (!configured) {
      await configurePurchases(accountId);
    } else {
      customerInfo = (await Purchases.logIn(accountId)).customerInfo;
    }
    if (sameSession(target, desired)) {
      publish({
        session: desired,
        association: "associated",
        customerInfo,
        operation: "idle",
      });
      if (!customerInfo) {
        void refresh(desired);
      }
    }
  }

  /** Settles one mutation before applying the newest desired target, without retaining a queue. */
  function associate(): Promise<void> {
    if (identityInFlight) {
      return identityInFlight;
    }
    const desired = target;
    const prepareGuest = guestCatalog !== "idle";
    identityInFlight = (async () => {
      try {
        const configured = await Purchases.isConfigured();
        if (!sameSession(target, desired)) {
          return;
        }
        if (desired?.accountId) {
          await associateAccount(desired, configured, desired.accountId);
          return;
        }
        if (configured) {
          await detachNativeAccount(prepareGuest);
        } else if (prepareGuest) {
          const id = await catalogIdentity();
          if (!sameSession(target, desired)) {
            return;
          }
          await configurePurchases(id);
        }
        if (prepareGuest && sameSession(target, desired)) {
          guestCatalog = "ready";
        }
      } catch {
        diagnose("association", "failed");
        if (sameSession(target, desired) && desired?.accountId) {
          publish({
            session: desired,
            association: "failed",
            customerInfo: null,
            operation: "idle",
          });
        }
      }
    })().finally(() => {
      identityInFlight = null;
      if (
        !sameSession(target, desired) ||
        prepareGuest !== (guestCatalog !== "idle")
      ) {
        return associate();
      }
    });
    return identityInFlight;
  }

  /** Accepts current SDK evidence directly; a normal refresh without supplied information never delays command feedback. */
  async function completeOperation(
    session: SessionSnapshot,
    operation: ProOperation,
    customerInfo?: CustomerInfo,
  ) {
    const current = associatedEvidence(session);
    if (!current) {
      return;
    }
    if (customerInfo) {
      latestRead = null;
    }
    const nextInfo = customerInfo ?? current.customerInfo;
    publish({
      ...current,
      operation: verifiedProOperation(operation, nextInfo),
      customerInfo: nextInfo,
    });
    if (operation === "pending" || operation === "failed") {
      diagnose("operation", operation);
    }
    if (!customerInfo) {
      void refresh(session);
    }
  }

  return {
    getSnapshot: () => evidence,

    /** Subscribes to transient evidence; disposing removes only this observer. */
    subscribe(listener: () => void) {
      listeners.add(listener);
      return () => {
        listeners.delete(listener);
      };
    },

    /** Consumes F05 publication immediately; null detaches presentation and requests native logout. */
    setTarget(next: SessionSnapshot | null) {
      if (sameSession(target, next)) {
        return;
      }
      target = next;
      guestCatalog = "idle";
      latestRead = null;
      publish(
        next?.accountId
          ? {
              session: next,
              association: "pending",
              customerInfo: null,
              operation: "idle",
            }
          : null,
      );
      void associate();
    },

    refresh,

    /** Prepares product reads under a non-account identity after prior mutations settle. */
    async prepareGuestCatalog(session: SessionSnapshot): Promise<boolean> {
      if (
        session.accountId ||
        !sameSession(target, session) ||
        !nativePurchasesKey()
      ) {
        return false;
      }
      if (guestCatalog !== "ready") {
        guestCatalog = "requested";
        await associate();
      }
      return sameSession(target, session) && guestCatalog === "ready";
    },

    /** Waits only for current native identity association, never for an entitlement read or disposed view. */
    async prepare(session: SessionSnapshot): Promise<boolean> {
      if (!sameSession(target, session) || !session.accountId) {
        return false;
      }
      if (!associatedEvidence(session)) {
        await associate();
      }
      return associatedEvidence(session) !== null;
    },

    completeOperation,
  };
}

/** One owner for the process-wide native SDK, surviving React provider remounts. */
export const proSession = createProSession();
