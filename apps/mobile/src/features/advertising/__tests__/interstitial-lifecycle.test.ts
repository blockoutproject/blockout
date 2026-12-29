import * as Sentry from "@sentry/react-native";
import { AdEventType, type AdError } from "react-native-google-mobile-ads";
import { createInterstitialLifecycle } from "../interstitial-lifecycle";
import { controlledInterstitial } from "../test-support/interstitial";

jest.mock("react-native-google-mobile-ads", () => ({
  AdEventType: {
    LOADED: "loaded",
    OPENED: "opened",
    CLOSED: "closed",
    ERROR: "error",
  },
  InterstitialAd: { createForAdRequest: () => mockCreateAd() },
}));
jest.mock("@sentry/react-native", () => ({ captureException: jest.fn() }));

const mockCreateAd = jest.fn(controlledInterstitial);

function freeLifecycle() {
  let free = true;
  let permitted = true;
  const lifecycle = createInterstitialLifecycle({
    adUnitId: "test-unit",
    isFree: () => free,
    canLoad: () => permitted,
    onPresentationChange: jest.fn(),
  });
  return {
    ...lifecycle,
    setFree: (value: boolean) => {
      free = value;
    },
    setPermission: (value: boolean) => {
      permitted = value;
    },
  };
}

function openNine(lifecycle: ReturnType<typeof createInterstitialLifecycle>) {
  const open = jest.fn();
  for (let index = 0; index < 9; index++) {
    lifecycle.openDestination(open, () => true);
  }
  expect(open).toHaveBeenCalledTimes(9);
}

beforeEach(() => jest.clearAllMocks());
afterEach(() => jest.restoreAllMocks());

it("shows ready interstitials on the first opening and every ten openings thereafter", () => {
  // Given
  const lifecycle = freeLifecycle();
  lifecycle.preload();
  const ad = mockCreateAd.mock.results[0].value;
  ad.emit(AdEventType.LOADED);
  const open = jest.fn();

  // When
  lifecycle.openDestination(open, () => true);

  // Then
  expect(mockCreateAd).toHaveBeenCalledTimes(1);
  expect(ad.load).toHaveBeenCalledTimes(1);
  expect(ad.show).toHaveBeenCalledTimes(1);
  expect(open).not.toHaveBeenCalled();
  ad.emit(AdEventType.OPENED);
  ad.emit(AdEventType.CLOSED);
  expect(open).toHaveBeenCalledTimes(1);
  expect(ad.destroy).toHaveBeenCalledTimes(1);
  for (const completedOpportunities of [1, 2]) {
    const replacement = mockCreateAd.mock.results[completedOpportunities].value;
    replacement.emit(AdEventType.LOADED);
    openNine(lifecycle);
    expect(replacement.show).not.toHaveBeenCalled();
    lifecycle.openDestination(open, () => true);
    expect(replacement.show).toHaveBeenCalledTimes(1);
    expect(open).toHaveBeenCalledTimes(completedOpportunities);
    replacement.emit(AdEventType.OPENED);
    replacement.emit(AdEventType.CLOSED);
    expect(open).toHaveBeenCalledTimes(completedOpportunities + 1);
  }
});

it("offers the first ad on the next opening after permission is granted", () => {
  // Given
  const lifecycle = freeLifecycle();
  lifecycle.setPermission(false);
  const first = jest.fn();

  // When
  lifecycle.openDestination(first, () => true);
  expect(mockCreateAd).not.toHaveBeenCalled();
  lifecycle.setPermission(true);
  lifecycle.preload();
  const ad = mockCreateAd.mock.results[0].value;
  ad.emit(AdEventType.LOADED);

  // Then
  expect(first).toHaveBeenCalledTimes(1);
  expect(ad.show).not.toHaveBeenCalled();
  const second = jest.fn();
  lifecycle.openDestination(second, () => true);
  expect(ad.show).toHaveBeenCalledTimes(1);
  expect(second).not.toHaveBeenCalled();
});

it("ignores repeated taps while a presenting ad owns the accepted action", () => {
  // Given
  const lifecycle = freeLifecycle();
  lifecycle.preload();
  const ad = mockCreateAd.mock.results[0].value;
  ad.emit(AdEventType.LOADED);
  const open = jest.fn();
  lifecycle.openDestination(open, () => true);

  // When
  lifecycle.openDestination(open, () => true);
  ad.emit(AdEventType.OPENED);
  ad.emit(AdEventType.CLOSED);

  // Then
  expect(open).toHaveBeenCalledTimes(1);
  const replacement = mockCreateAd.mock.results[1].value;
  replacement.emit(AdEventType.LOADED);
  openNine(lifecycle);
  expect(replacement.show).not.toHaveBeenCalled();
  lifecycle.openDestination(jest.fn(), () => true);
  expect(replacement.show).toHaveBeenCalledTimes(1);
});

it("offers the first ad on the next opening after it finishes loading", () => {
  // Given
  const lifecycle = freeLifecycle();
  lifecycle.preload();
  const ad = mockCreateAd.mock.results[0].value;
  const open = jest.fn();

  // When
  lifecycle.openDestination(open, () => true);
  lifecycle.openDestination(open, () => true);
  ad.emit(AdEventType.LOADED);

  // Then
  expect(open).toHaveBeenCalledTimes(2);
  expect(ad.show).not.toHaveBeenCalled();
  lifecycle.openDestination(open, () => true);
  expect(ad.show).toHaveBeenCalledTimes(1);
  expect(open).toHaveBeenCalledTimes(2);
});

it("keeps ten openings between opportunities after the first ad, even when a slot is missed", () => {
  // Given
  const lifecycle = freeLifecycle();
  lifecycle.preload();
  const first = mockCreateAd.mock.results[0].value;
  const open = jest.fn();
  lifecycle.openDestination(open, () => true);
  lifecycle.openDestination(open, () => true);
  first.emit(AdEventType.LOADED);
  lifecycle.openDestination(open, () => true);
  first.emit(AdEventType.OPENED);
  first.emit(AdEventType.CLOSED);
  const replacement = mockCreateAd.mock.results[1].value;

  // When
  openNine(lifecycle);
  lifecycle.openDestination(open, () => true);
  replacement.emit(AdEventType.LOADED);
  openNine(lifecycle);

  // Then
  expect(open).toHaveBeenCalledTimes(4);
  expect(replacement.show).not.toHaveBeenCalled();
  lifecycle.openDestination(jest.fn(), () => true);
  expect(replacement.show).toHaveBeenCalledTimes(1);
});

it("discards expired preparation and does not present its replacement late", () => {
  // Given
  const clock = jest.spyOn(Date, "now").mockReturnValue(0);
  const lifecycle = freeLifecycle();
  lifecycle.preload();
  const ad = mockCreateAd.mock.results[0].value;
  ad.emit(AdEventType.LOADED);
  clock.mockReturnValue(60 * 60 * 1000);
  const open = jest.fn();

  // When
  lifecycle.openDestination(open, () => true);

  // Then
  expect(open).toHaveBeenCalledTimes(1);
  expect(ad.show).not.toHaveBeenCalled();
  expect(ad.destroy).toHaveBeenCalledTimes(1);
  const replacement = mockCreateAd.mock.results[1].value;
  replacement.emit(AdEventType.LOADED);
  expect(replacement.show).not.toHaveBeenCalled();
});

it.each(["closed", "error", "rejected"] as const)(
  "releases a destination exactly once after %s",
  async (outcome) => {
    // Given
    const lifecycle = freeLifecycle();
    lifecycle.preload();
    const ad = mockCreateAd.mock.results[0].value;
    ad.emit(AdEventType.LOADED);
    if (outcome === "rejected") {
      ad.show.mockRejectedValueOnce(new Error("Native presentation failed"));
    }
    const open = jest.fn();

    // When
    lifecycle.openDestination(open, () => true);
    if (outcome === "closed") {
      ad.emit(AdEventType.OPENED);
      ad.emit(AdEventType.CLOSED);
    } else if (outcome === "error") {
      ad.emit(AdEventType.ERROR);
    }
    await Promise.resolve();
    ad.emit(AdEventType.CLOSED);
    ad.emit(AdEventType.ERROR);

    // Then
    expect(open).toHaveBeenCalledTimes(1);
    expect(ad.destroy).toHaveBeenCalledTimes(1);
  },
);

it("keeps the first ad due when show resolves then fails before opening", async () => {
  // Given
  const lifecycle = freeLifecycle();
  lifecycle.preload();
  const failed = mockCreateAd.mock.results[0].value;
  failed.emit(AdEventType.LOADED);
  const open = jest.fn();

  // When
  lifecycle.openDestination(open, () => true);
  await Promise.resolve();
  failed.emit(AdEventType.ERROR);
  failed.emit(AdEventType.OPENED);
  lifecycle.preload();
  const next = mockCreateAd.mock.results[1].value;
  next.emit(AdEventType.LOADED);
  lifecycle.openDestination(open, () => true);

  // Then
  expect(open).toHaveBeenCalledTimes(1);
  expect(next.show).toHaveBeenCalledTimes(1);
});

it("does not advance the count for Pro or reuse preparation after eligibility is lost", () => {
  // Given
  const lifecycle = freeLifecycle();
  lifecycle.preload();
  const previous = mockCreateAd.mock.results[0].value;
  previous.emit(AdEventType.LOADED);
  lifecycle.setFree(false);
  const open = jest.fn();

  // When
  lifecycle.openDestination(open, () => true);

  // Then
  expect(open).toHaveBeenCalledTimes(1);
  expect(previous.show).not.toHaveBeenCalled();
  expect(previous.destroy).toHaveBeenCalledTimes(1);
  lifecycle.setFree(true);
  lifecycle.preload();
  const current = mockCreateAd.mock.results[1].value;
  current.emit(AdEventType.LOADED);
  lifecycle.openDestination(open, () => true);
  expect(current.show).toHaveBeenCalledTimes(1);
  expect(open).toHaveBeenCalledTimes(1);
});

it("does not release an obsolete destination or prepare again after eligibility is lost", () => {
  // Given
  const lifecycle = freeLifecycle();
  lifecycle.preload();
  const ad = mockCreateAd.mock.results[0].value;
  ad.emit(AdEventType.LOADED);
  let current = true;
  const open = jest.fn();
  lifecycle.openDestination(open, () => current);

  // When
  current = false;
  lifecycle.setFree(false);
  ad.emit(AdEventType.CLOSED);

  // Then
  expect(open).not.toHaveBeenCalled();
  expect(mockCreateAd).toHaveBeenCalledTimes(1);
});

it.each(["no-fill", "mediation-no-fill"])(
  "silently retries %s on the next eligible action",
  (reason) => {
    // Given
    const report = jest.spyOn(Sentry, "captureException");
    const lifecycle = freeLifecycle();
    lifecycle.preload();
    const ad = mockCreateAd.mock.results[0].value;
    const error = Object.assign(new Error("Provider details"), {
      reason,
    }) as AdError;
    const open = jest.fn();

    // When
    ad.emit(AdEventType.ERROR, error);

    // Then
    expect(report).not.toHaveBeenCalled();
    expect(mockCreateAd).toHaveBeenCalledTimes(1);
    lifecycle.openDestination(open, () => true);
    expect(open).toHaveBeenCalledTimes(1);
    expect(mockCreateAd).toHaveBeenCalledTimes(2);
  },
);
