import Purchases, {
  type PurchasesEntitlementInfo,
} from "react-native-purchases";
import {
  customerInfo,
  entitlement,
  inactiveCustomerInfo,
} from "../test-support/customer-info";
import {
  getProState,
  type ProOperation,
  type ProSessionState,
} from "../pro-state";

const { VERIFICATION_RESULT } = Purchases;
const session = {
  subject: "auth0|00000000-0000-4000-8000-000000000001",
  accountId: "00000000-0000-4000-8000-000000000001",
};
const account = { status: "authenticated", ...session } as const;
const active = { "Blockout Pro": entitlement() };
const native: ProSessionState = {
  session,
  association: "associated",
  operation: "idle",
  customerInfo: customerInfo({
    active,
    all: active,
    verification: VERIFICATION_RESULT.NOT_REQUESTED,
  }),
};

it("gives guests no former entitlement or operation presentation", () => {
  // Given
  const previous = { ...native, operation: "pending" as const };
  const guest = { status: "guest", subject: null, accountId: null } as const;

  // When
  const state = getProState(guest, previous);

  // Then
  expect(state).toEqual({ status: "guest" });
});

it("requires usable-account establishment before consuming native state", () => {
  // Given
  const unestablished = { ...account, subject: null, accountId: null };

  // When
  const state = getProState(unestablished, native);

  // Then
  expect(state).toEqual({
    status: "unavailable",
    reason: "account",
    operation: "idle",
  });
});

it.each([
  "restoring",
  "authentication-error",
  "reauthentication-required",
  "initialization-error",
] as const)("does not publish rights while authentication is %s", (status) => {
  // When
  const state = getProState({ ...account, status }, native);

  // Then
  expect(state).toEqual({
    status: "unavailable",
    reason: "account",
    operation: "idle",
  });
});

it.each(["pending", "failed"] as const)(
  "keeps association %s distinct from inactivity",
  (association) => {
    // Given
    const evidence = { ...native, association };

    // When
    const state = getProState(account, evidence);

    // Then
    expect(state).toEqual({
      status: "unavailable",
      reason: `association-${association}`,
      operation: "idle",
    });
  },
);

it("waits for association when there is no evidence for this session", () => {
  // When
  const state = getProState(account, null);

  // Then
  expect(state).toEqual({
    status: "unavailable",
    reason: "association-pending",
    operation: "idle",
  });
});

it.each(["idle", "failed", "pending", "completed"] satisfies ProOperation[])(
  "keeps missing or failed native reads unavailable after an operation marked %s",
  (operation) => {
    // Given
    const evidence = { ...native, customerInfo: null, operation };

    // When
    const state = getProState(account, evidence);

    // Then
    expect(state).toEqual({
      status: "unavailable",
      reason: "customer-info",
      operation,
    });
  },
);

it.each([
  { label: "paid with renewal disabled", values: { willRenew: false } },
  {
    label: "paid with a billing issue",
    values: {
      billingIssueDetectedAt: "2026-01-15T00:00:00Z",
      billingIssueDetectedAtMillis: 1768435200000,
    },
  },
  {
    label: "temporary gift",
    values: { store: "PROMOTIONAL", willRenew: false },
  },
  {
    label: "open-ended gift",
    values: {
      store: "PROMOTIONAL",
      willRenew: false,
      expirationDate: null,
      expirationDateMillis: null,
    },
  },
  {
    label: "unknown native metadata",
    values: {
      store: "UNKNOWN_STORE",
      ownershipType: "UNKNOWN",
      periodType: "UNRECOGNIZED",
      expirationDate: null,
      expirationDateMillis: null,
    },
  },
] satisfies {
  label: string;
  values: Partial<PurchasesEntitlementInfo>;
}[])(
  "preserves SDK-active $label without recalculating dates or inferring paid origin",
  ({ values }) => {
    // Given: dates intentionally precede today; only the SDK decides active/cache validity.
    const right = entitlement(values);
    const active = { "Blockout Pro": right };
    const evidence = {
      ...native,
      customerInfo: customerInfo({
        active,
        all: active,
        verification: VERIFICATION_RESULT.NOT_REQUESTED,
      }),
    };

    // When
    const state = getProState(account, evidence);

    // Then
    expect(state).toEqual({
      status: "active",
      entitlement: right,
      operation: "idle",
    });
    if (state.status === "active") {
      expect(state.entitlement).toBe(right);
    }
  },
);

it("uses the active map rather than historical rights, other entitlements or subscription products", () => {
  // Given
  const info = customerInfo({
    active: {
      "Other entitlement": entitlement({ identifier: "Other entitlement" }),
    },
    all: { "Blockout Pro": entitlement({ isActive: false }) },
    verification: VERIFICATION_RESULT.NOT_REQUESTED,
  });
  const evidence = {
    ...native,
    customerInfo: { ...info, activeSubscriptions: ["monthly"] },
  };

  // When
  const state = getProState(account, evidence);

  // Then
  expect(state).toEqual({ status: "inactive", operation: "idle" });
});

it.each([
  "cancelled",
  "pending",
  "failed",
  "completed",
] satisfies ProOperation[])(
  "preserves independent active rights when the operation is %s",
  (operation) => {
    // Given
    const evidence = { ...native, operation };

    // When
    const state = getProState(account, evidence);

    // Then
    expect(state).toEqual({
      status: "active",
      entitlement: active["Blockout Pro"],
      operation,
    });
  },
);

it.each(["cancelled", "pending", "completed"] satisfies ProOperation[])(
  "does not invent Pro activation from an operation marked %s",
  (operation) => {
    // Given
    const evidence = {
      ...native,
      operation,
      customerInfo: inactiveCustomerInfo(),
    };

    // When
    const state = getProState(account, evidence);

    // Then
    expect(state).toEqual({ status: "inactive", operation });
  },
);

it("discards prior rights immediately on a direct account switch", () => {
  // Given
  const nextAccount = {
    ...account,
    subject: "auth0|00000000-0000-4000-8000-000000000002",
    accountId: "00000000-0000-4000-8000-000000000002",
  };

  // When
  const state = getProState(nextAccount, native);

  // Then
  expect(state).toEqual({
    status: "unavailable",
    reason: "association-pending",
    operation: "idle",
  });
});
