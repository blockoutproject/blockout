import AsyncStorage from "@react-native-async-storage/async-storage";
import * as Sentry from "@sentry/react-native";
import type { SessionSnapshot } from "@/features/accounts";
import { waitFor } from "@testing-library/react-native";
import Purchases from "react-native-purchases";
import { createProSession } from "../pro-session";
import { customerInfo, entitlement } from "../test-support/customer-info";

jest.mock("expo-constants", () => ({
  __esModule: true,
  default: {
    expoConfig: { extra: { revenueCat: { iosApiKey: "test_public" } } },
  },
}));
jest.mock("react-native-purchases", () => ({
  __esModule: true,
  default: jest.requireActual("../test-support/native-purchases").mockPurchases,
}));
jest.mock("@sentry/react-native", () => ({ captureException: jest.fn() }));
const a = "00000000-0000-4000-8000-000000000001";
const b = "00000000-0000-4000-8000-000000000002";
const info = customerInfo({
  active: {},
  all: {},
  verification: Purchases.VERIFICATION_RESULT.NOT_REQUESTED,
});
let session: SessionSnapshot;
let owner: ReturnType<typeof createProSession>;
beforeEach(async () => {
  await AsyncStorage.clear();
  jest.clearAllMocks();
  let configured = false;
  jest.mocked(Purchases.configure).mockImplementation(() => {
    configured = true;
  });
  jest
    .mocked(Purchases.isConfigured)
    .mockReset()
    .mockImplementation(async () => configured);
  jest.mocked(Purchases.isAnonymous).mockResolvedValue(false);
  jest
    .mocked(Purchases.logIn)
    .mockResolvedValue({ customerInfo: info, created: false });
  jest.mocked(Purchases.logOut).mockResolvedValue(info);
  jest.mocked(Purchases.getCustomerInfo).mockResolvedValue(info);
  session = { subject: null, accountId: null };
  owner = createProSession();
});

it("configures on the first usable account when no guest catalog was requested", async () => {
  // Given
  owner.setTarget({ ...session });
  expect(Purchases.configure).not.toHaveBeenCalled();

  // When
  session = { subject: `auth0|${a}`, accountId: a };
  owner.setTarget(session);
  await waitFor(() => expect(owner.getSnapshot()?.customerInfo).toBe(info));
  session = { subject: `auth0|${b}`, accountId: b };
  owner.setTarget(session);

  // Then
  await waitFor(() => expect(Purchases.logIn).toHaveBeenCalledWith(b));
  expect(Purchases.configure).toHaveBeenCalledTimes(1);
  expect(Purchases.configure).toHaveBeenCalledWith({
    apiKey: "test_public",
    appUserID: a,
  });
});

it("keeps the cold guest catalog identity separate from accounts across launches", async () => {
  // Given
  owner.setTarget(session);

  // When
  await expect(owner.prepareGuestCatalog(session)).resolves.toBe(true);
  const firstConfiguration = jest.mocked(Purchases.configure).mock.calls[0][0];

  // Then
  expect(firstConfiguration).toEqual({
    apiKey: "test_public",
    appUserID: expect.stringMatching(/^pro-catalog-/u),
  });
  expect(Purchases.getCustomerInfo).not.toHaveBeenCalled();
  expect(owner.getSnapshot()).toBeNull();

  // When: restart with an unconfigured process and the same installation storage.
  let configured = false;
  jest
    .mocked(Purchases.isConfigured)
    .mockImplementation(async () => configured);
  jest.mocked(Purchases.configure).mockImplementation(() => {
    configured = true;
  });
  const restartedOwner = createProSession();
  restartedOwner.setTarget(session);
  await expect(restartedOwner.prepareGuestCatalog(session)).resolves.toBe(true);

  // Then
  expect(Purchases.configure).toHaveBeenCalledTimes(2);
  expect(Purchases.configure).toHaveBeenLastCalledWith(firstConfiguration);
  expect(Purchases.getCustomerInfo).not.toHaveBeenCalled();
});

it("waits for native logout before preparing the guest catalog and discards an obsolete request", async () => {
  // Given
  session = { subject: `auth0|${a}`, accountId: a };
  owner.setTarget(session);
  await waitFor(() => expect(owner.getSnapshot()?.customerInfo).toBe(info));
  const logout = Promise.withResolvers<typeof info>();
  jest.mocked(Purchases.logOut).mockReturnValueOnce(logout.promise);
  const guest = { subject: null, accountId: null };
  owner.setTarget(guest);
  await waitFor(() => expect(Purchases.logOut).toHaveBeenCalledTimes(1));

  // When
  const preparingCatalog = owner.prepareGuestCatalog(guest);
  session = { subject: `auth0|${b}`, accountId: b };
  owner.setTarget(session);
  expect(Purchases.logIn).not.toHaveBeenCalled();
  logout.resolve(info);

  // Then
  await expect(preparingCatalog).resolves.toBe(false);
  await waitFor(() => expect(Purchases.logIn).toHaveBeenCalledWith(b));
  expect(owner.getSnapshot()?.session).toEqual(session);
});

it("accepts current login-supplied rights without another information read", async () => {
  // Given
  session = { subject: `auth0|${a}`, accountId: a };
  owner.setTarget(session);
  await waitFor(() => expect(owner.getSnapshot()?.customerInfo).toBe(info));
  const active = { "Blockout Pro": entitlement() };
  const loginInfo = customerInfo({
    active,
    all: active,
    verification: Purchases.VERIFICATION_RESULT.NOT_REQUESTED,
  });
  jest
    .mocked(Purchases.logIn)
    .mockResolvedValueOnce({ customerInfo: loginInfo, created: false });
  jest.mocked(Purchases.getCustomerInfo).mockClear();

  // When
  session = { subject: `auth0|${b}`, accountId: b };
  owner.setTarget(session);

  // Then
  await waitFor(() =>
    expect(owner.getSnapshot()?.customerInfo).toBe(loginInfo),
  );
  expect(Purchases.getCustomerInfo).not.toHaveBeenCalled();
});

it("keeps known rights without notifying subscribers when an attributed read fails", async () => {
  // Given
  session = { subject: `auth0|${a}`, accountId: a };
  owner.setTarget(session);
  await waitFor(() => expect(owner.getSnapshot()?.customerInfo).toBe(info));
  const knownEvidence = owner.getSnapshot();
  const onEvidenceChange = jest.fn();
  const unsubscribe = owner.subscribe(onEvidenceChange);
  jest
    .mocked(Purchases.getCustomerInfo)
    .mockClear()
    .mockRejectedValueOnce(new Error("Synthetic private SDK payload"));

  // When
  await owner.refresh(session);
  unsubscribe();

  // Then
  expect(Purchases.getCustomerInfo).toHaveBeenCalledTimes(1);
  expect(owner.getSnapshot()).toBe(knownEvidence);
  expect(Sentry.captureException).toHaveBeenCalledTimes(1);
  expect(Sentry.captureException).toHaveBeenCalledWith(
    new Error("Pro verification"),
    { tags: { feature: "pro", operation: "read", outcome: "failed" } },
  );
  expect(onEvidenceChange).toHaveBeenCalledTimes(0);
});

it("retains the snapshot without notifying subscribers when a successful read supplies the same evidence", async () => {
  // Given
  session = { subject: `auth0|${a}`, accountId: a };
  owner.setTarget(session);
  await waitFor(() => expect(owner.getSnapshot()?.customerInfo).toBe(info));
  const knownEvidence = owner.getSnapshot();
  const onEvidenceChange = jest.fn();
  const unsubscribe = owner.subscribe(onEvidenceChange);
  jest
    .mocked(Purchases.getCustomerInfo)
    .mockClear()
    .mockResolvedValueOnce(info);

  // When
  await owner.refresh(session);
  unsubscribe();

  // Then
  expect(Purchases.getCustomerInfo).toHaveBeenCalledTimes(1);
  expect(owner.getSnapshot()).toBe(knownEvidence);
  expect(onEvidenceChange).toHaveBeenCalledTimes(0);
});

it.each(["completed", "failed"])(
  "retires an older %s read when a current operation supplies information",
  async (outcome) => {
    // Given
    session = { subject: `auth0|${a}`, accountId: a };
    owner.setTarget(session);
    await waitFor(() => expect(owner.getSnapshot()?.customerInfo).toBe(info));
    const earlier = Promise.withResolvers<typeof info>();
    jest.mocked(Purchases.getCustomerInfo).mockReturnValueOnce(earlier.promise);
    const reading = owner.refresh(session);
    const supplied = {
      ...info,
      originalAppUserId: "current-synthetic-customer",
    };
    const reads = jest.mocked(Purchases.getCustomerInfo).mock.calls.length;

    // When
    await owner.completeOperation(session, "restored", supplied);

    // Then
    expect(owner.getSnapshot()?.customerInfo).toBe(supplied);
    expect(Purchases.getCustomerInfo).toHaveBeenCalledTimes(reads);

    // When
    if (outcome === "completed") {
      earlier.resolve(info);
    } else {
      earlier.reject(new Error("Obsolete native read"));
    }
    await reading;

    // Then
    expect(owner.getSnapshot()?.customerInfo).toBe(supplied);
  },
);

it("finishes configuration before logging out when its account is erased", async () => {
  // Given
  const configured = Promise.withResolvers<boolean>();
  jest
    .mocked(Purchases.isConfigured)
    .mockResolvedValueOnce(false)
    .mockReturnValueOnce(configured.promise);
  session = { subject: `auth0|${a}`, accountId: a };
  owner.setTarget(session);
  await waitFor(() => expect(Purchases.configure).toHaveBeenCalledTimes(1));

  // When
  session = { subject: null, accountId: null };
  owner.setTarget(session);

  // Then
  expect(owner.getSnapshot()).toBeNull();
  expect(Purchases.logOut).not.toHaveBeenCalled();

  // When
  configured.resolve(true);

  // Then
  await waitFor(() => expect(Purchases.logOut).toHaveBeenCalledTimes(1));
  expect(Purchases.getCustomerInfo).not.toHaveBeenCalled();
});

it.each([
  { label: "the same account", target: a },
  { label: "another account", target: b },
])(
  "settles configuration before applying the latest target $label, skipping obsolete guests",
  async ({ target }) => {
    // Given: configure is void; isConfigured is the SDK's asynchronous setup check.
    const configured = Promise.withResolvers<boolean>();
    jest
      .mocked(Purchases.isConfigured)
      .mockResolvedValueOnce(false)
      .mockReturnValueOnce(configured.promise);
    session = { subject: `auth0|${a}`, accountId: a };
    owner.setTarget(session);
    await waitFor(() => expect(Purchases.configure).toHaveBeenCalledTimes(1));

    // When
    session = { subject: null, accountId: null };
    owner.setTarget(session);
    session = { subject: `auth0|${target}`, accountId: target };
    owner.setTarget(session);
    expect(owner.getSnapshot()?.customerInfo ?? null).toBeNull();
    expect(Purchases.logIn).not.toHaveBeenCalled();
    expect(Purchases.logOut).not.toHaveBeenCalled();
    configured.resolve(true);

    // Then
    await waitFor(() =>
      expect(owner.getSnapshot()?.session).toEqual({ ...session }),
    );
    await waitFor(() => expect(owner.getSnapshot()?.customerInfo).toBe(info));
    expect(Purchases.logIn).toHaveBeenCalledTimes(target === a ? 0 : 1);
    if (target !== a) {
      expect(Purchases.logIn).toHaveBeenCalledWith(target);
    }
    expect(Purchases.logOut).not.toHaveBeenCalled();
  },
);

it("clears immediately on accepted erasure and waits for login before native logout", async () => {
  // Given
  session = { subject: `auth0|${a}`, accountId: a };
  owner.setTarget(session);
  await waitFor(() => expect(owner.getSnapshot()?.customerInfo).toBe(info));
  const login =
    Promise.withResolvers<Awaited<ReturnType<typeof Purchases.logIn>>>();
  jest.mocked(Purchases.logIn).mockReturnValueOnce(login.promise);
  session = { subject: `auth0|${b}`, accountId: b };
  owner.setTarget(session);

  // When
  session = { subject: null, accountId: null };
  owner.setTarget(session);

  // Then
  expect(owner.getSnapshot()).toBeNull();
  expect(Purchases.logOut).not.toHaveBeenCalled();

  // When
  login.resolve({ customerInfo: info, created: false });

  // Then
  await waitFor(() => expect(Purchases.logOut).toHaveBeenCalledTimes(1));
  expect(owner.getSnapshot()).toBeNull();
});

it("waits for logout before login and skips an intermediate known account", async () => {
  // Given
  session = { subject: `auth0|${a}`, accountId: a };
  owner.setTarget(session);
  await waitFor(() => expect(owner.getSnapshot()?.customerInfo).toBe(info));
  const logout = Promise.withResolvers<typeof info>();
  jest.mocked(Purchases.logOut).mockReturnValueOnce(logout.promise);
  session = { subject: null, accountId: null };
  owner.setTarget(session);
  await waitFor(() => expect(Purchases.logOut).toHaveBeenCalledTimes(1));

  // When
  session = { subject: `auth0|${b}`, accountId: b };
  owner.setTarget(session);
  session = { subject: `auth0|${a}`, accountId: a };
  owner.setTarget(session);
  expect(Purchases.logIn).not.toHaveBeenCalled();
  logout.resolve(info);

  // Then
  await waitFor(() => expect(owner.getSnapshot()?.customerInfo).toBe(info));
  expect(Purchases.logIn).toHaveBeenCalledTimes(1);
  expect(Purchases.logIn).toHaveBeenCalledWith(a);
});

it("leaves a failed current association unavailable until explicit retry", async () => {
  // Given
  session = { subject: `auth0|${a}`, accountId: a };
  owner.setTarget(session);
  await waitFor(() => expect(owner.getSnapshot()?.customerInfo).toBe(info));
  jest
    .mocked(Purchases.logIn)
    .mockRejectedValueOnce(new Error("private SDK payload"));
  session = { subject: `auth0|${b}`, accountId: b };
  owner.setTarget(session);
  await waitFor(() => expect(owner.getSnapshot()?.association).toBe("failed"));

  // When
  owner.setTarget({ ...session });
  await owner.refresh({ ...session });
  expect(Purchases.logIn).toHaveBeenCalledTimes(1);
  await owner.prepare({ ...session });

  // Then
  await waitFor(() => expect(owner.getSnapshot()?.customerInfo).toBe(info));
  expect(Purchases.logIn).toHaveBeenCalledTimes(2);
});

it.each([
  { label: "the same account", target: a },
  { label: "another account", target: b },
])(
  "rejects an old read after guest and return to $label",
  async ({ target }) => {
    // Given
    const read = Promise.withResolvers<typeof info>();
    jest.mocked(Purchases.getCustomerInfo).mockReturnValueOnce(read.promise);
    session = { subject: `auth0|${a}`, accountId: a };
    owner.setTarget(session);
    await waitFor(() =>
      expect(Purchases.getCustomerInfo).toHaveBeenCalledTimes(1),
    );

    // When
    session = { subject: null, accountId: null };
    owner.setTarget(session);
    session = { subject: `auth0|${target}`, accountId: target };
    owner.setTarget(session);
    await waitFor(() => expect(owner.getSnapshot()?.customerInfo).toBe(info));
    read.resolve({ ...info, originalAppUserId: "obsolete-synthetic-customer" });
    await read.promise;

    // Then
    expect(owner.getSnapshot()?.session).toEqual({ ...session });
    expect(owner.getSnapshot()?.customerInfo).toBe(info);
    expect(Purchases.configure).toHaveBeenCalledTimes(1);
  },
);

it("uses SDK configuration when a React owner is recreated", async () => {
  // Given: the native process already configured RevenueCat before this owner existed.
  jest.mocked(Purchases.isConfigured).mockResolvedValue(true);

  // When
  session = { subject: `auth0|${a}`, accountId: a };
  owner.setTarget(session);

  // Then
  await waitFor(() => expect(owner.getSnapshot()?.customerInfo).toBe(info));
  expect(Purchases.configure).not.toHaveBeenCalled();
  expect(Purchases.logIn).toHaveBeenCalledWith(a);
});

it("abandons an obsolete account before mutating native identity after an SDK configuration read", async () => {
  // Given
  const configured = Promise.withResolvers<boolean>();
  jest.mocked(Purchases.isConfigured).mockReturnValueOnce(configured.promise);
  session = { subject: `auth0|${a}`, accountId: a };
  owner.setTarget(session);

  // When
  session = { subject: `auth0|${b}`, accountId: b };
  owner.setTarget(session);
  configured.resolve(false);

  // Then
  await waitFor(() => expect(owner.getSnapshot()?.customerInfo).toBe(info));
  expect(Purchases.configure).toHaveBeenCalledTimes(1);
  expect(Purchases.configure).toHaveBeenCalledWith({
    apiKey: "test_public",
    appUserID: b,
  });
  expect(Purchases.logIn).not.toHaveBeenCalled();
});
