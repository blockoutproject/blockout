import { ApiError, type ApiFetchOptions } from "@/shared/api/api-fetch";
import { useApplicationAccess } from "./queries/use-application-access";
import { accessPresentation } from "./state/access-presentation";

/** Adds explicit maintenance intent; each backend request still owns current authorization. */
export function useOrdinaryRequest() {
  const {
    bypass: choice,
    query,
    clearBypass,
    invalidate,
  } = useApplicationAccess();
  const bypass = query.data?.maintenance.active ? choice : undefined;
  return {
    admitted: accessPresentation(query, bypass !== undefined).ordinary,
    bypass,
    /** Explicit sign-in can return a different principal after this choice was captured. */
    request(
      options: ApiFetchOptions,
      subject = bypass?.subject,
    ): ApiFetchOptions {
      const headers = new Headers(options.headers);
      headers.delete("Blockout-Maintenance-Bypass");
      if (bypass && bypass.subject === subject) {
        if (!headers.has("Authorization")) {
          throw new ApiError("http", 401);
        }
        headers.set("Blockout-Maintenance-Bypass", "true");
      }
      return {
        ...options,
        headers,
        onHttpError(error) {
          if ([401, 403, 503].includes(error.status ?? 0)) {
            clearBypass();
            void invalidate();
          }
        },
      };
    },
  };
}
