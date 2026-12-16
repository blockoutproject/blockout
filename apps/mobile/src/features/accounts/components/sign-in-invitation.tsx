import { Image } from "expo-image";
import { ChevronRight, X } from "lucide-react-native";
import type { PropsWithChildren } from "react";
import { StyleSheet, Text, View } from "react-native";
import { Button } from "@/shared/components/button";
import { LoadingGroup } from "@/shared/components/loading-group";
import { ButtonSkeleton } from "@/shared/components/button-skeleton";
import { IconButton } from "@/shared/components/icon-button";
import { Skeleton } from "@/shared/components/skeleton";
import { SheetViewport } from "@/shared/components/sheet";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { signInAppearance } from "./sign-in-appearance";
import { SignInBackdrop } from "./sign-in-backdrop";

const sceneHeight = 160;
const sceneAspectRatio = 343 / 176.42;
const sheetHeroPadding = tokens.spacing["2xl"];

interface SignInInvitationBodyProps extends PropsWithChildren {
  message: string;
  onSignIn(): void;
  label?: string;
  loading?: boolean;
}

interface SignInInvitationCardProps extends SignInInvitationBodyProps {
  raised?: boolean;
}

/** Uses the native sheet as the invitation surface, keeping its close control outside the decorative artwork. */
export function SignInInvitationSheet({
  onClose,
  children,
}: Readonly<PropsWithChildren<{ onClose(): void }>>) {
  const { scheme } = useTheme();
  return (
    <SheetViewport>
      <View style={styles.close}>
        <IconButton surface="header" label="Fermer" onPress={onClose}>
          <X
            accessible={false}
            size={tokens.size.icon.lg}
            color={signInAppearance[scheme].ink}
          />
        </IconButton>
      </View>
      {children}
    </SheetViewport>
  );
}

/** Reserves the known invitation card while session restoration decides whether guest actions may be exposed. */
export function SignInInvitationLoading() {
  return (
    <LoadingGroup label="Chargement de la connexion">
      <Skeleton height={sceneHeight + 2 * sheetHeroPadding} shape="rectangle" />
      <View style={styles.content}>
        <Skeleton />
        <Skeleton width="70%" />
        <ButtonSkeleton />
      </View>
    </LoadingGroup>
  );
}

/** Renders the approved invitation without imposing a modal, navigation or session owner. */
export function SignInInvitationCard({
  raised = false,
  ...bodyProps
}: Readonly<SignInInvitationCardProps>) {
  const { colors } = useTheme();
  return (
    <View
      style={[
        styles.card,
        raised
          ? colors.card.raised
          : {
              borderColor: colors.border,
              backgroundColor: colors.raised,
              borderWidth: tokens.border.thin,
            },
      ]}
    >
      <SignInInvitationBody {...bodyProps} />
    </View>
  );
}

export function SignInInvitationBody({
  message,
  onSignIn,
  label = "Se connecter",
  loading = false,
  presentation = "card",
  children,
}: Readonly<SignInInvitationBodyProps & { presentation?: "card" | "sheet" }>) {
  const { colors, scheme } = useTheme();
  const { athlete, ink } = signInAppearance[scheme];
  const inSheet = presentation === "sheet";
  return (
    <>
      <View
        accessible={false}
        importantForAccessibility="no-hide-descendants"
        style={[styles.hero, inSheet && styles.sheetHero]}
      >
        <SignInBackdrop />
        <View style={styles.illustration}>
          <View style={styles.scene}>
            <Image
              source={require("../../../../assets/accounts/invitation-title.svg")}
              tintColor={ink}
              style={styles.title}
              contentFit="contain"
            />
            <Image
              source={athlete}
              style={[styles.athlete, inSheet && styles.sheetAthlete]}
              contentFit="contain"
            />
          </View>
        </View>
      </View>
      <View style={styles.content}>
        <Text style={[tokens.typography.strong, { color: colors.text }]}>
          {message}
        </Text>
        {children}
        <Button
          label={label}
          loading={loading}
          fullWidth
          trailingIcon={ChevronRight}
          onPress={onSignIn}
        />
      </View>
    </>
  );
}

const styles = StyleSheet.create({
  card: {
    alignSelf: "stretch",
    borderRadius: tokens.radius.panel,
    overflow: "hidden",
  },
  close: {
    position: "absolute",
    top: tokens.spacing.sm,
    right: tokens.spacing.sm,
    zIndex: 2,
  },
  hero: {
    paddingVertical: tokens.spacing.md,
    alignItems: "center",
    justifyContent: "center",
    zIndex: 1,
  },
  sheetHero: { paddingVertical: sheetHeroPadding },
  // The title centers vertically; the athlete keeps its independent top clearance and lower overflow.
  illustration: {
    width: "100%",
    maxWidth: sceneHeight * sceneAspectRatio,
  },
  // Resolve the available width before applying the aspect ratio, including a narrower card.
  scene: {
    width: "100%",
    aspectRatio: sceneAspectRatio,
    justifyContent: "center",
  },
  title: {
    marginLeft: "4.3275%",
    width: "54.5863%",
    aspectRatio: 187.2309 / 178.6349,
  },
  athlete: {
    position: "absolute",
    left: "50.1237%",
    top: "-11%",
    width: "46.5%",
    aspectRatio: 2 / 3,
    zIndex: 1,
  },
  sheetAthlete: { width: "49.5%" },
  content: {
    padding: tokens.spacing.lg,
    paddingTop: tokens.spacing.md,
    gap: tokens.spacing.md,
  },
} as const);
