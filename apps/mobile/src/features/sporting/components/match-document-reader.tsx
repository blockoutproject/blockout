import { useLayoutEffect, useState, useEffectEvent } from "react";
import { ScrollView, StyleSheet, View } from "react-native";
import { useQuery } from "@tanstack/react-query";
import { useNavigation } from "expo-router";
import Pdf from "react-native-pdf";
import { SafeAreaView } from "react-native-safe-area-context";
import { X } from "lucide-react-native";
import type { File } from "expo-file-system";
import type { MatchDocumentKindEnum } from "../../../../.generated/schemas/index.zod";
import { useAccountSession } from "@/features/accounts/current-account";
import { useOrdinaryRequest } from "@/features/access/ordinary-request";
import { useSupportOrigin } from "@/features/support";
import { ApiError } from "@/shared/api/api-fetch";
import { Page } from "@/shared/components/page";
import { ScreenState } from "@/shared/components/screen-state";
import { ErrorState } from "@/shared/components/state-card";
import { LoadingGroup } from "@/shared/components/loading-group";
import { Skeleton } from "@/shared/components/skeleton";
import { IconButton } from "@/shared/components/icon-button";
import { PageHeader } from "@/shared/components/page-header";
import { hiddenScrollIndicators } from "@/shared/native/scroll-indicators";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { useConsultationQueries } from "../api/use-consultation-queries";
import {
  downloadMatchDocument,
  matchDocumentLabels,
  releaseMatchDocument,
} from "../api/match-document";

/** Observe the authorized Match without issuing another read or dismissing it on focus loss. */
export function MatchDocumentReader({
  matchId,
  kind,
}: Readonly<{ matchId: string; kind: string }>) {
  const navigation = useNavigation();
  const admission = useOrdinaryRequest();
  const [openingBypass] = useState(admission.bypass);
  const queries = useConsultationQueries();
  const { data } = useQuery({ ...queries.match(matchId), enabled: false });
  const document = data?.documents.find((item) => item.kind === kind);
  const current =
    admission.admitted && openingBypass === admission.bypass && !!document;
  const { colors } = useTheme();
  useLayoutEffect(() => {
    if (!current) {
      navigation.goBack();
    }
  }, [current, navigation]);
  if (!current) {
    return null;
  }
  return (
    <Page>
      <PageHeader
        title={matchDocumentLabels[document.kind]}
        back={false}
        action={
          <IconButton
            surface="header"
            label="Fermer le document"
            onPress={navigation.goBack}
          >
            <X
              accessible={false}
              size={tokens.size.icon.lg}
              color={colors.icon}
            />
          </IconButton>
        }
      />
      <SafeAreaView edges={["bottom"]} style={styles.pdf}>
        <DocumentAttempt
          key={`${matchId}:${document.kind}`}
          matchId={matchId}
          kind={document.kind}
        />
      </SafeAreaView>
    </Page>
  );
}

/** Owns cancellable file attempts and decoding; Retry retains its card until the native reader completes. */
function DocumentAttempt({
  matchId,
  kind,
}: Readonly<{ matchId: string; kind: MatchDocumentKindEnum }>) {
  useSupportOrigin({ screen: "match", targetId: matchId, action: "document" });
  const session = useAccountSession();
  const admission = useOrdinaryRequest();
  const [attempt, setAttempt] = useState(0);
  const [state, setState] = useState<{
    file?: File;
    status: "loading" | "failed" | "ready";
  }>({
    status: "loading",
  });
  const { colors } = useTheme();
  /** Captures only the current admission/credentials for this native attempt, without restarting it on rerenders. */
  const request = useEffectEvent(async (signal: AbortSignal) => {
    if (!admission.admitted) {
      throw new ApiError("http", 403);
    }
    const credentials = admission.bypass
      ? await session.getCredentials()
      : undefined;
    signal.throwIfAborted();
    if (admission.bypass && !credentials) {
      throw new ApiError("http", 401);
    }
    return admission.request({
      signal,
      headers: credentials
        ? { Authorization: `Bearer ${credentials.accessToken}` }
        : undefined,
    });
  });
  useLayoutEffect(() => {
    const controller = new AbortController();
    let file: File | undefined;

    /** Ordinary public reads never request credentials; bypass uses the captured principal once. */
    async function open() {
      try {
        file = await downloadMatchDocument(
          matchId,
          kind,
          await request(controller.signal),
        );
        if (controller.signal.aborted) {
          releaseMatchDocument(file);
        } else {
          setState({ file, status: "loading" });
        }
      } catch {
        if (!controller.signal.aborted) {
          setState({ status: "failed" });
        }
      }
    }

    void open();
    return () => {
      controller.abort();
      if (file) {
        releaseMatchDocument(file);
      }
    };
  }, [matchId, kind, attempt]);
  const retrying = attempt > 0 && state.status === "loading";
  const showError = state.status === "failed" || retrying;
  return (
    <View style={styles.pdf}>
      {state.file && (
        <View
          style={[styles.pdf, showError && styles.hiddenReader]}
          pointerEvents={showError ? "none" : "auto"}
          accessibilityElementsHidden={showError}
          importantForAccessibility={showError ? "no-hide-descendants" : "auto"}
        >
          <Pdf
            key={state.file.uri}
            style={[styles.pdf, { backgroundColor: colors.canvas }]}
            source={{ uri: state.file.uri }}
            renderActivityIndicator={() =>
              showError ? <></> : <DocumentLoading />
            }
            onLoadComplete={() =>
              setState((current) => ({ ...current, status: "ready" }))
            }
            onError={() => {
              if (state.file) {
                releaseMatchDocument(state.file);
              }
              setState({ status: "failed" });
            }}
          />
        </View>
      )}
      {showError ? (
        <ScrollView
          {...hiddenScrollIndicators}
          style={styles.stateOverlay}
          contentContainerStyle={styles.stateContent}
        >
          <ScreenState>
            <ErrorState
              retrying={retrying}
              onRetry={() => {
                setState({ status: "loading" });
                setAttempt((value) => value + 1);
              }}
            />
          </ScreenState>
        </ScrollView>
      ) : (
        !state.file && <DocumentLoading />
      )}
    </View>
  );
}

/** Both native pending slots use the approved reader's shared text skeletons. */
function DocumentLoading() {
  return (
    <LoadingGroup label="Chargement du document" style={styles.loading}>
      <Skeleton width="64%" height={tokens.typography.heading.lineHeight} />
      <Skeleton height={tokens.typography.body.lineHeight} />
      <Skeleton width="76%" height={tokens.typography.body.lineHeight} />
    </LoadingGroup>
  );
}

const styles = StyleSheet.create({
  pdf: { flex: 1 },
  hiddenReader: { opacity: 0 },
  stateOverlay: StyleSheet.absoluteFill,
  stateContent: { flexGrow: 1 },
  loading: {
    flex: 1,
    width: "100%",
    padding: tokens.spacing.screen,
    gap: tokens.spacing.lg,
  },
});
