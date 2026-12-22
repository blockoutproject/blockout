import { useRouter } from "expo-router";
import {
  createContext,
  type Dispatch,
  type SetStateAction,
  useContext,
  useLayoutEffect,
} from "react";
import { useAccountSession } from "@/features/accounts/current-account";
import { ActionFeedbackProvider } from "@/shared/components/action-feedback";
import { GateView, type GateViewProps } from "./gate-view";

export type Preview =
  | { gate: "maintenance"; maintenance: GateViewProps["maintenance"] }
  | { gate: "update"; updateMessage: string | null; storeUrl: string | null };

export type SettingsPreview = Preview & { owner: string };

export const SettingsPreviewContext = createContext<{
  preview?: SettingsPreview;
  setPreview: Dispatch<SetStateAction<SettingsPreview | undefined>>;
} | null>(null);

/** Only the authorized editor can supply a local preview. Leaving it retires its store feedback. */
export function SettingsPreviewScreen() {
  const { preview, setPreview } = useContext(SettingsPreviewContext) ?? {};
  const router = useRouter();
  const session = useAccountSession();
  useLayoutEffect(() => () => setPreview?.(undefined), [setPreview]);
  if (!preview) {
    return null;
  }
  return (
    <ActionFeedbackProvider scopeKey={session.subject ?? "guest"}>
      <GateView {...preview} onClose={() => router.back()} />
    </ActionFeedbackProvider>
  );
}
