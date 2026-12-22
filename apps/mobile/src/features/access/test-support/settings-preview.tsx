import { renderRouter } from "expo-router/testing-library";
import type { QueryClient } from "@tanstack/react-query";
import OperationsLayout from "@/app/(operations)/_layout";
import MaintenanceRoute from "@/app/(operations)/administration/maintenance";
import ApplicationVersionsRoute from "@/app/(operations)/administration/application-versions";
import SettingsPreviewRoute from "@/app/(operations)/administration/settings-preview";
import {
  AccessAdmissionProvider,
  useAccessAdmission,
} from "../queries/use-access-admission";
import { AdministrationProviders } from "./administration-providers";

function AuthorizedStack() {
  const { operations } = useAccessAdmission();
  return operations ? <OperationsLayout /> : null;
}

/** Mount both settings routes with the real permission guards, preview and Back stack. */
export function renderSettingsPreview(
  endpoint: "maintenance" | "application-versions",
  publicClient: QueryClient,
  onClient: (current: QueryClient) => void,
) {
  return renderRouter(
    {
      _layout: AuthorizedStack,
      "administration/maintenance": MaintenanceRoute,
      "administration/application-versions": ApplicationVersionsRoute,
      "administration/settings-preview": SettingsPreviewRoute,
      "administration/index": () => null,
      "administration/classification/[kind]/[id]": () => null,
      "administration/mapping/index": () => null,
      "administration/mapping/[packId]": () => null,
      "administration/mapping/filters": () => null,
      "administration/divisions/index": () => null,
      "administration/divisions/filters": () => null,
      "administration/divisions/[id]": () => null,
      "administration/divisions/new": () => null,
      "administration/presentation/[kind]/[id]": () => null,
      collection: () => null,
    },
    {
      initialUrl: "/administration/" + endpoint,
      wrapper: ({ children }) => (
        <AdministrationProviders
          publicClient={publicClient}
          onClient={onClient}
        >
          <AccessAdmissionProvider>{children}</AccessAdmissionProvider>
        </AdministrationProviders>
      ),
    },
  );
}
