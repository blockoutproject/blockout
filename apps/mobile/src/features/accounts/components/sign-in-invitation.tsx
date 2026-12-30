import { Image } from "expo-image";
import { ChevronRight, X } from "lucide-react-native";
import type { PropsWithChildren } from "react";
import { StyleSheet, Text, View } from "react-native";
import { Button } from "@/shared/components/button";
import { ButtonSkeleton } from "@/shared/components/button-skeleton";
import { IconButton } from "@/shared/components/icon-button";
import { LoadingGroup } from "@/shared/components/loading-group";
import { SheetContent, SheetViewport } from "@/shared/components/sheet";
import { Skeleton } from "@/shared/components/skeleton";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { signInAppearance } from "./sign-in-appearance";

interface SignInInvitationProps {
  title?: string;
  message?: string;
  onSignIn(): void;
  label?: string;
  loading?: boolean;
}

/** One inline card for Profile, protected actions and account recovery. The caller owns the session. */
export function SignInInvitationCard({
  title = "Vos équipes, à vos côtés.",
  message,
  onSignIn,
  label = "Se connecter",
  loading = false,
}: Readonly<SignInInvitationProps>) {
  const { colors, scheme } = useTheme();
  return (
    <View
      style={[
        styles.invitation,
        {
          backgroundColor: scheme === "light" ? colors.subtle : colors.surface,
        },
      ]}
    >
      <View aria-hidden style={styles.artwork}>
        <View style={[styles.backdrop, { backgroundColor: colors.text }]} />
        <Image
          source={require("../../../../assets/accounts/invitation-title.svg")}
          tintColor={colors.onAccent}
          style={styles.title}
          contentFit="contain"
        />
        <Image
          source={signInAppearance[scheme].athlete}
          style={styles.athlete}
          contentFit="contain"
        />
      </View>
      <View style={styles.content}>
        <View style={styles.copy}>
          <Text
            style={[
              tokens.typography.profileInvitation,
              { color: colors.text },
            ]}
          >
            {title}
          </Text>
          {message && (
            <Text
              style={[tokens.typography.body, { color: colors.secondaryText }]}
            >
              {message}
            </Text>
          )}
        </View>
        <Button
          label={label}
          onPress={onSignIn}
          loading={loading}
          trailingIcon={ChevronRight}
          fullWidth
        />
      </View>
    </View>
  );
}

/** Keep the sheet dismissal separate from the shared card and its primary action. */
export function SignInInvitationSheet({
  onClose,
  children,
}: Readonly<PropsWithChildren<{ onClose(): void }>>) {
  const { colors } = useTheme();
  return (
    <SheetViewport>
      <View style={styles.close}>
        <IconButton surface="header" label="Fermer" onPress={onClose}>
          <X
            accessible={false}
            size={tokens.size.icon.lg}
            color={colors.icon}
          />
        </IconButton>
      </View>
      <SheetContent>{children}</SheetContent>
    </SheetViewport>
  );
}

export function SignInInvitationLoading() {
  return (
    <LoadingGroup label="Chargement de la connexion">
      <View style={styles.artwork}>
        <Skeleton height="100%" shape="rectangle" />
      </View>
      <View style={styles.content}>
        <Skeleton />
        <Skeleton width="70%" />
        <ButtonSkeleton />
      </View>
    </LoadingGroup>
  );
}

const styles = StyleSheet.create({
  close: {
    position: "absolute",
    top: tokens.spacing.sm,
    right: tokens.spacing.sm,
    zIndex: 1,
  },
  invitation: { alignSelf: "stretch", borderRadius: tokens.radius.invitation },
  // Keep the athlete's transparent margins and overhang proportional to the 343-point scene.
  artwork: {
    alignSelf: "center",
    width: "100%",
    maxWidth: 343,
    aspectRatio: 343 / 214.4,
  },
  backdrop: {
    position: "absolute",
    top: "14.5%",
    bottom: "14.5%",
    left: "6.2%",
    right: "6.2%",
    borderRadius: tokens.radius.lg,
    transform: tokens.slant,
  },
  title: {
    position: "absolute",
    left: "9.62%",
    top: "22.67%",
    width: "37.5%",
    aspectRatio: 128.6 / 122.7,
  },
  athlete: {
    position: "absolute",
    left: "44.6%",
    top: "-3.87%",
    width: "47.94%",
    aspectRatio: 2 / 3,
  },
  content: {
    padding: tokens.spacing.lg,
    paddingTop: 14,
    gap: tokens.spacing.lg,
  },
  copy: { gap: tokens.spacing.sm },
});
