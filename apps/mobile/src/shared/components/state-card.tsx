import { Inbox, RotateCcw, TriangleAlert } from "lucide-react-native";
import type { ReactNode } from "react";
import { StyleSheet, Text, View } from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { Button } from "./button";
import { CardIcon } from "./card-icon";
import { ERROR_CARD_TITLE, TECHNICAL_ERROR_HELP } from "./error-copy";
import { RaisedCard } from "./surface";

/** Empty content has contextual public copy; it never represents an unsuccessful read. */
export interface EmptyStateProps {
  title: string;
  description?: string;
  children?: ReactNode;
}

export function EmptyState({
  title,
  description,
  children,
}: Readonly<EmptyStateProps>) {
  return (
    <StateCard kind="empty" title={title} description={description}>
      {children}
    </StateCard>
  );
}

/** Opaque failure presentation; the owner supplies a safe retry or contextual action content. */
export interface ErrorStateProps {
  /** Approved contextual failure copy; omitted consumers retain the common opaque error title. */
  title?: string;
  /** Approved recovery guidance without transport, permission or provider details. */
  description?: string;
  onRetry?: () => void;
  retrying?: boolean;
  children?: ReactNode;
}

export function ErrorState({
  title = ERROR_CARD_TITLE,
  description = TECHNICAL_ERROR_HELP,
  onRetry,
  retrying = false,
  children,
}: Readonly<ErrorStateProps>) {
  return (
    <StateCard kind="error" title={title} description={description}>
      {onRetry ? (
        <>
          <Button
            label="Réessayer"
            trailingIcon={RotateCcw}
            fullWidth
            elevated={false}
            onPress={onRetry}
            loading={retrying}
          />
          {children}
        </>
      ) : (
        children
      )}
    </StateCard>
  );
}

/** Owns the card surface and content; ScreenState owns its placement. */
function StateCard({
  kind,
  title,
  description,
  children,
}: Readonly<EmptyStateProps & { kind: "empty" | "error" }>) {
  const { colors, scheme } = useTheme();
  return (
    <RaisedCard
      icon={
        kind === "error" ? (
          <CardIcon icon={TriangleAlert} tone="error" />
        ) : (
          <CardIcon icon={Inbox} />
        )
      }
      actions={children && <View style={styles.actions}>{children}</View>}
      style={[
        styles.card,
        kind === "empty" &&
          scheme === "light" && { backgroundColor: colors.raised },
      ]}
    >
      <Text
        accessibilityRole={kind === "error" ? "alert" : "header"}
        accessibilityLiveRegion="polite"
        style={[styles.title, { color: colors.text }]}
      >
        {title}
      </Text>
      {description && (
        <Text style={[styles.description, { color: colors.secondaryText }]}>
          {description}
        </Text>
      )}
    </RaisedCard>
  );
}

const styles = StyleSheet.create({
  card: {
    width: "100%",
    maxWidth: tokens.layout.width.compact,
    alignSelf: "center",
  },
  title: tokens.typography.heading,
  description: tokens.typography.body,
  actions: { gap: tokens.layout.actions.gap },
});
