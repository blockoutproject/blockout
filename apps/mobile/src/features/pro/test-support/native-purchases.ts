import type Purchases from "react-native-purchases";
import type { CustomerInfo } from "react-native-purchases";

/** Native I/O double only; each suite controls outcomes and resets its own lifecycle. */
export const mockPurchases = {
  PURCHASES_ERROR_CODE: jest.requireActual<
    typeof import("react-native-purchases")
  >("react-native-purchases").PURCHASES_ERROR_CODE,
  configure: jest.fn<
    ReturnType<typeof Purchases.configure>,
    Parameters<typeof Purchases.configure>
  >(),
  isConfigured: jest.fn<ReturnType<typeof Purchases.isConfigured>, []>(),
  isAnonymous: jest.fn<ReturnType<typeof Purchases.isAnonymous>, []>(),
  getAppUserID: jest.fn<ReturnType<typeof Purchases.getAppUserID>, []>(),
  logIn: jest.fn<
    ReturnType<typeof Purchases.logIn>,
    Parameters<typeof Purchases.logIn>
  >(),
  logOut: jest.fn<ReturnType<typeof Purchases.logOut>, []>(),
  getCustomerInfo: jest.fn<ReturnType<typeof Purchases.getCustomerInfo>, []>(),
  restorePurchases: jest.fn<
    ReturnType<typeof Purchases.restorePurchases>,
    []
  >(),
  getOfferings: jest.fn<ReturnType<typeof Purchases.getOfferings>, []>(),
  addCustomerInfoUpdateListener: jest.fn<
    ReturnType<typeof Purchases.addCustomerInfoUpdateListener>,
    Parameters<typeof Purchases.addCustomerInfoUpdateListener>
  >(),
  removeCustomerInfoUpdateListener: jest.fn<
    ReturnType<typeof Purchases.removeCustomerInfoUpdateListener>,
    Parameters<typeof Purchases.removeCustomerInfoUpdateListener>
  >(),
  setLogHandler: jest.fn<
    ReturnType<typeof Purchases.setLogHandler>,
    Parameters<typeof Purchases.setLogHandler>
  >(),
  VERIFICATION_RESULT: jest.requireActual<
    typeof import("react-native-purchases")
  >("react-native-purchases").default.VERIFICATION_RESULT,
};

/** A fresh SDK instance that returns the supplied rights on login and reads. */
export function preparePurchases(info: CustomerInfo) {
  let configured = false;
  mockPurchases.configure.mockReset().mockImplementation(() => {
    configured = true;
  });
  mockPurchases.isConfigured
    .mockReset()
    .mockImplementation(async () => configured);
  mockPurchases.isAnonymous.mockReset().mockResolvedValue(false);
  mockPurchases.getCustomerInfo.mockReset().mockResolvedValue(info);
  mockPurchases.logIn
    .mockReset()
    .mockResolvedValue({ customerInfo: info, created: false });
  mockPurchases.logOut.mockReset().mockResolvedValue(info);
}
