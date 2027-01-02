import type { UseQueryResult } from "@tanstack/react-query";
import { Platform } from "react-native";
import type { ApplicationAccessResponse } from "../../../../.generated/schemas/index.zod";
import { installedVersionStatus } from "../native/installed-version";

type AccessQuery = Pick<
  UseQueryResult<ApplicationAccessResponse>,
  "data" | "error" | "isFetching"
>;

/** A failed read stays closed. Maintenance precedes updates even when an outdated client requests a bypass. */
export function accessPresentation(
  { data, error, isFetching }: AccessQuery,
  bypassRequested = false,
) {
  const versions =
    Platform.OS === "ios" ? data?.versions.ios : data?.versions.android;
  const version = versions
    ? installedVersionStatus(versions.minimumVersion)
    : "unavailable";
  const maintenance =
    data?.maintenance.active === true &&
    !(bypassRequested && version === "satisfied");
  const failed = error != null;
  const ordinary = !failed && version === "satisfied" && !maintenance;
  let gate: "maintenance" | "update" | "checking" | "unavailable";
  if (failed) {
    gate = "unavailable";
  } else if (maintenance) {
    gate = "maintenance";
  } else if (version === "outdated") {
    gate = "update";
  } else {
    gate = isFetching && !data ? "checking" : "unavailable";
  }
  return { versions, version, ordinary, gate } as const;
}
