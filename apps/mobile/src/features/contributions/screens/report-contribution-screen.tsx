import { isResourceReadRefused } from "@/shared/api/access-denied";
import { zodResolver } from "@hookform/resolvers/zod";
import { useQuery, type UseQueryResult } from "@tanstack/react-query";
import { useRouter } from "expo-router";
import { CircleCheck } from "lucide-react-native";
import { Controller, useForm, useFormState } from "react-hook-form";
import { StyleSheet, Text, View } from "react-native";
import { z } from "zod";
import type {
  CreateStreamReportRequest,
  MatchDetailResponse,
} from "../../../../.generated/schemas/index.zod";
import { ApiError } from "@/shared/api/api-fetch";
import { useActionFeedback } from "@/shared/components/action-feedback";
import { ActionGroup } from "@/shared/components/action-group";
import { Button } from "@/shared/components/button";
import { FormScrollView } from "@/shared/components/form-scroll-view";
import { Page, PageContent } from "@/shared/components/page";
import { PageHeader } from "@/shared/components/page-header";
import { ContributionReportLoading } from "../components/contribution-loading";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { ScreenState } from "@/shared/components/screen-state";

import { Surface } from "@/shared/components/surface";
import { TextField } from "@/shared/components/text-field";
import { useDiscardChanges } from "@/shared/forms/use-discard-changes";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import {
  AccountSessionFeedback,
  useOpenSignInInvitation,
} from "@/features/accounts/current-account";

import {
  MatchSummary,
  useConsultationQueries,
} from "@/features/sporting/match-consultation";
import { useContributionReport } from "../api/contribution-reports";

/** Captured F03 identity; every explicit attempt keeps this exact version. */
export interface ReportContributionScreenProps {
  matchId: string;
  contributionId: string;
  /** The public address viewed beside this version; display only, never sent to the report API. */
  contributionUrl?: string;
}

const reasonSchema = z.object({
  reason: z.string().trim().min(1, "Indiquez le motif du signalement."),
});

/** Ordinary report route; F05 owns session recovery before private reads, with no deferred report or F10 support payload. */
export function ReportContributionScreen({
  matchId,
  contributionId,
  contributionUrl,
}: Readonly<ReportContributionScreenProps>) {
  const reporting = useContributionReport(matchId, contributionId);
  const match = useQuery(useConsultationQueries().match(matchId));
  const openSignInInvitation = useOpenSignInInvitation();
  const authenticated = reporting.session.status === "authenticated";
  const sessionPending =
    reporting.session.status === "restoring" || !!reporting.session.operation;

  const requiredRead = !reporting.usable
    ? reporting.account
    : ([reporting.account, match, reporting.query].find(hasReadError) ??
      (!match.data ? match : reporting.query));
  const readFailed = hasReadError(requiredRead);
  const blocked =
    !reporting.usable ||
    !match.data ||
    readFailed ||
    (!reporting.query.data && !reporting.command.data?.reported);
  const initialLoading = !authenticated
    ? sessionPending
    : !readFailed && requiredRead.isLoading;
  const FeedbackLayout = initialLoading ? PageContent : ScreenState;

  return (
    <Page header={<PageHeader title="Lien de diffusion" />}>
      <FormScrollView>
        {blocked && (
          <FeedbackLayout>
            {reporting.session.status === "guest" ? (
              <Button
                label="Se connecter"
                onPress={() => openSignInInvitation("stream-report")}
              />
            ) : !authenticated ? (
              <AccountSessionFeedback
                loadingContent={<ContributionReportLoading />}
              />
            ) : (
              <ReadFeedback
                failed={!reporting.usable && !reporting.account.isPending}
                query={requiredRead}
                loadingContent={<ContributionReportLoading />}
              />
            )}
          </FeedbackLayout>
        )}
        <PageContent style={blocked ? styles.hidden : undefined}>
          {match.data && !hasReadError(match) && (
            <MatchSummary match={match.data.match} presentation="context" />
          )}
          <ReportForm
            key={`${reporting.session.subject}:${reporting.session.accountId}:${contributionId}`}
            matchId={matchId}
            contributionId={contributionId}
            contributionUrl={contributionUrl}
            reporting={reporting}
            match={match}
          />
        </PageContent>
      </FormScrollView>
    </Page>
  );
}

/** The retained report reason always belongs to the viewed version. */
function ReportForm({
  matchId,
  contributionId,
  contributionUrl,
  reporting,
  match,
}: Readonly<
  ReportContributionScreenProps & {
    reporting: ReturnType<typeof useContributionReport>;
    match: UseQueryResult<MatchDetailResponse>;
  }
>) {
  const { colors } = useTheme();
  const router = useRouter();
  const feedback = useActionFeedback();
  const { command, query } = reporting;
  const { control, handleSubmit, reset, setError } =
    useForm<CreateStreamReportRequest>({
      resolver: zodResolver(reasonSchema),
      defaultValues: { reason: "" },
    });
  const { isDirty } = useFormState({ control });
  const matchAvailable =
    match.data !== undefined && !isResourceReadRefused(match.error);
  const currentVersionUrl =
    match.data?.streamContributionId === contributionId
      ? match.data.streamUrl
      : undefined;
  const targetUrl = matchAvailable
    ? (contributionUrl ?? currentVersionUrl)
    : undefined;
  const reported =
    command.data?.reported === true ||
    (reporting.usable &&
      matchAvailable &&
      !isResourceReadRefused(query.error) &&
      query.data?.reported === true);
  const disablePrevention = useDiscardChanges(isDirty && !reported, () => {
    reset({ reason: "" });
  });
  const busy = command.isPending;
  const disabled = !reporting.usable || !matchAvailable || !query.data || busy;

  /** Explicit cancellation abandons this draft and returns without invoking a write. */
  function cancel() {
    reset({ reason: "" });
    disablePrevention();
    router.dismissTo({ pathname: "/matches/[matchId]", params: { matchId } });
  }

  /** Sends one validated private reason, preserving refusals and ignoring obsolete session/route callbacks. */
  async function send(body: CreateStreamReportRequest) {
    if (disabled || reported) {
      return;
    }
    feedback.clear();
    const attempt = command.mutateAsync(body);
    try {
      await attempt;
      reset({ reason: "" });
    } catch (error) {
      if (error instanceof ApiError && error.status === 422) {
        setError("reason", {
          message: "Le signalement a été refusé. Votre saisie est conservée.",
        });
      } else {
        feedback.error();
      }
    }
  }

  return (
    <Surface>
      <Text
        accessibilityRole="header"
        style={[tokens.typography.title, { color: colors.text }]}
      >
        Signaler ce lien
      </Text>
      {targetUrl && (
        <Text
          style={[
            reported ? tokens.typography.metadata : tokens.typography.body,
            { color: reported ? colors.secondaryText : colors.text },
          ]}
        >
          {targetUrl}
        </Text>
      )}
      {reported ? (
        <View style={styles.reported}>
          <CircleCheck
            accessible={false}
            color={colors.onSuccessSubtle}
            size={tokens.size.icon.md}
          />
          <Text
            accessibilityLiveRegion="polite"
            style={[
              tokens.typography.body,
              styles.reportedMessage,
              { color: colors.text },
            ]}
          >
            {command.data
              ? "Votre signalement a été envoyé."
              : "Vous avez déjà signalé ce lien."}
          </Text>
        </View>
      ) : (
        <View style={styles.form}>
          <Text style={[tokens.typography.body, { color: colors.text }]}>
            Votre motif reste privé et vise uniquement ce lien.
          </Text>
          <Controller
            control={control}
            name="reason"
            render={({ field, fieldState }) => (
              <TextField
                ref={field.ref}
                label="Motif du signalement"
                multiline
                value={field.value}
                onChangeText={field.onChange}
                onBlur={field.onBlur}
                editable={!command.isPending}
                error={fieldState.error?.message}
              />
            )}
          />
          <ActionGroup>
            <Button
              label="Envoyer le signalement"
              fullWidth
              loading={command.isPending}
              disabled={disabled}
              onPress={() => void handleSubmit(send)()}
            />
            <Button
              label="Annuler"
              variant="secondary"
              fullWidth
              disabled={command.isPending}
              onPress={cancel}
            />
          </ActionGroup>
        </View>
      )}
    </Surface>
  );
}

const styles = StyleSheet.create({
  hidden: { display: "none" },
  form: { gap: tokens.layout.form.gap },
  reported: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
  },
  reportedMessage: { flex: 1 },
});
