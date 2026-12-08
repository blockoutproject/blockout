export function divisionStatusFromParam(status: string | undefined) {
  return status === "inactive" ? "inactive" : "active";
}
