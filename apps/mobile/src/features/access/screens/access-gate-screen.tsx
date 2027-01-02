import { useRouter } from "expo-router";
import { GateView } from "../components/gate-view";
import { useAccessAdmission } from "../queries/use-access-admission";
import { useApplicationAccess } from "../queries/use-application-access";
import { accessPresentation } from "../state/access-presentation";

/** Displays public results even while first-install credential initialization has not mounted Auth0. */
export function StartupAccessGate() {
  const access = useApplicationAccess();
  const presentation = accessPresentation(access.query);
  return (
    <GateView
      gate={presentation.ordinary ? "checking" : presentation.gate}
      maintenance={access.query.data?.maintenance}
      updateMessage={access.query.data?.versions?.message}
      storeUrl={presentation.versions?.storeUrl}
      query={access.query}
      onRefresh={access.retry}
    />
  );
}

/** Renders the current block and offers technical administration only when its landing page has a usable command. */
export function AccessGateScreen() {
  const access = useAccessAdmission();
  const router = useRouter();
  return (
    <GateView
      gate={access.gate}
      maintenance={access.query.data?.maintenance}
      updateMessage={access.query.data?.versions?.message}
      storeUrl={access.versions?.storeUrl}
      query={access.query}
      onRefresh={access.retry}
      onAdministration={
        access.operations ? () => router.push("/administration") : undefined
      }
    />
  );
}
