import { Image } from "expo-image";
import { ChevronRight } from "lucide-react-native";
import { StyleSheet, Text, View } from "react-native";
import { Button } from "@/shared/components/button";
import { SheetCloseButton, SheetViewport } from "@/shared/components/sheet";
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

function useInvitationBackground() {
  const { colors, scheme } = useTheme();
  return scheme === "light" ? colors.subtle : colors.surface;
}

export function SignInInvitationCard(props: Readonly<SignInInvitationProps>) {
  const backgroundColor = useInvitationBackground();
  return (
    <View style={[styles.invitation, { backgroundColor }]}>
      <SignInInvitation {...props} />
    </View>
  );
}

/** Inline cards and native sheets supply their own surface. */
function SignInInvitation({
  title = "Vos équipes, à vos côtés.",
  message,
  onSignIn,
  label = "Se connecter",
  loading = false,
}: Readonly<SignInInvitationProps>) {
  const { colors, scheme } = useTheme();
  return (
    <>
      <View aria-hidden style={styles.artwork}>
        <View style={styles.scene}>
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
    </>
  );
}

export function SignInInvitationSheet({
  onClose,
  ...props
}: Readonly<SignInInvitationProps & { onClose(): void }>) {
  const backgroundColor = useInvitationBackground();
  return (
    <SheetViewport backgroundColor={backgroundColor}>
      <View style={styles.close}>
        <SheetCloseButton onClose={onClose} />
      </View>
      <View style={styles.sheet}>
        <SignInInvitation {...props} />
      </View>
    </SheetViewport>
  );
}

const styles = StyleSheet.create({
  sheet: { paddingTop: tokens.layout.section.gap },
  close: {
    position: "absolute",
    top: tokens.spacing.sm,
    right: tokens.spacing.sm,
    zIndex: 1,
  },
  invitation: { alignSelf: "stretch", borderRadius: tokens.radius.invitation },
  // Constrain the width before applying the aspect ratio in wider cards and sheets.
  artwork: {
    alignSelf: "center",
    width: "100%",
    maxWidth: 343,
  },
  scene: { aspectRatio: 343 / 214.4 },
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
    left: "13%",
    top: "22.67%",
    width: "37.5%",
    aspectRatio: 128.6 / 122.7,
  },
  athlete: {
    position: "absolute",
    left: "41%",
    top: "-3.87%",
    width: "47.94%",
    aspectRatio: 2 / 3,
  },
  content: {
    padding: tokens.spacing.lg,
    paddingTop: tokens.spacing.sm,
    gap: tokens.spacing.lg,
  },
  copy: { gap: tokens.spacing.sm },
});
