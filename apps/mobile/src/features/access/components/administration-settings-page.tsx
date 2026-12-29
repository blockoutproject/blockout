import type { UseQueryResult } from "@tanstack/react-query";
import { usePreventRemove } from "expo-router";
import { useState, type ReactNode } from "react";
import { Keyboard, StyleSheet, View } from "react-native";
import { useSupportOrigin } from "@/features/support";
import { useAccountSession } from "@/features/accounts/current-account";
import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { FormScrollView } from "@/shared/components/form-scroll-view";
import { Page, PageContent } from "@/shared/components/page";
import { PageHeader } from "@/shared/components/page-header";
import {
  hasReadError,
  ReadFeedback,
  type ReadFeedbackQuery,
} from "@/shared/components/read-feedback";
import { ScreenState } from "@/shared/components/screen-state";
import { AccessFeedback, type AccessFeedbackProps } from "./access-feedback";
import { GateView, type GateViewProps } from "./gate-view";

type Preview =
  | { gate: "maintenance"; maintenance: GateViewProps["maintenance"] }
  | { gate: "update"; updateMessage: string | null; storeUrl: string | null };

export interface SettingsPreview {
  visible: boolean;
  open(content: Preview): void;
}

interface AdministrationSettingsPageProps<Settings> {
  title: string;
  account: AccessFeedbackProps["account"] & Pick<UseQueryResult, "isLoading">;
  canManage: boolean;
  query: ReadFeedbackQuery &
    Pick<UseQueryResult<Settings>, "data" | "isLoading">;
  saving: boolean;
  loadingContent: ReactNode;
  renderForm(
    settings: Settings,
    disabled: boolean,
    preview: SettingsPreview,
  ): ReactNode;
}

/** The form and its local preview belong to the same account visit. */
export function AdministrationSettingsPage<Settings>(
  props: Readonly<AdministrationSettingsPageProps<Settings>>,
) {
  const { subject, accountId } = useAccountSession();
  return <SettingsEditor key={`${subject}:${accountId}`} {...props} />;
}

/** Hides blocked fields without replacing the same account's draft or native scroller. */
function SettingsEditor<Settings>({
  title,
  account,
  canManage,
  query,
  saving,
  loadingContent,
  renderForm,
}: Readonly<AdministrationSettingsPageProps<Settings>>) {
  const { status } = useAccountSession();
  const authenticated = status === "authenticated";
  const settings = authenticated ? query.data : undefined;
  const requiredRead =
    account.isPending || hasReadError(account) ? account : query;
  const failed = hasReadError(requiredRead);
  const admitted = authenticated && canManage;
  const blocked = !admitted || requiredRead.isPending || failed;
  const initialLoading =
    status === "restoring" || (!failed && requiredRead.isLoading);
  const FeedbackLayout = initialLoading ? PageContent : ScreenState;

  const [preview, setPreview] = useState<Preview>();
  if (preview && (blocked || saving)) {
    setPreview(undefined);
  }
  useSupportOrigin(
    preview
      ? {
          screen:
            preview.gate === "maintenance"
              ? "maintenance"
              : "application-versions",
          action: "preview",
        }
      : undefined,
  );
  usePreventRemove(!!preview, closePreview);

  function openPreview(content: Preview) {
    Keyboard.dismiss();
    setPreview(content);
  }

  function closePreview() {
    setPreview(undefined);
  }

  async function refresh() {
    if (!saving) {
      await query.refetch();
    }
  }

  return (
    <>
      <View
        style={styles.editor}
        aria-hidden={!!preview}
        pointerEvents={preview ? "none" : "auto"}
      >
        <Page header={<PageHeader title={title} />}>
          <FormScrollView
            refreshControl={
              <DataRefreshControl
                enabled={!blocked && !saving}
                fetching={query.isFetching}
                onRefresh={refresh}
              />
            }
          >
            {blocked && (
              <FeedbackLayout>
                {admitted ? (
                  <ReadFeedback
                    query={requiredRead}
                    loadingContent={loadingContent}
                  />
                ) : (
                  <AccessFeedback
                    sessionStatus={status}
                    account={account}
                    enabled={canManage}
                    loadingContent={loadingContent}
                  />
                )}
              </FeedbackLayout>
            )}
            <PageContent
              style={blocked ? styles.hidden : undefined}
              accessibilityElementsHidden={blocked}
              importantForAccessibility={
                blocked ? "no-hide-descendants" : "auto"
              }
            >
              {settings !== undefined &&
                renderForm(settings, blocked, {
                  visible: !!preview,
                  open: openPreview,
                })}
            </PageContent>
          </FormScrollView>
        </Page>
      </View>
      {preview && (
        <View style={StyleSheet.absoluteFill}>
          <GateView {...preview} onClose={closePreview} />
        </View>
      )}
    </>
  );
}

const styles = StyleSheet.create({
  editor: { flex: 1 },
  hidden: { display: "none" },
});
