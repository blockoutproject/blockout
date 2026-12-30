import { Image } from "expo-image";
import { ChevronRight } from "lucide-react-native";
import { StyleSheet, Text, View } from "react-native";
import { Button } from "@/shared/components/button";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { signInAppearance } from "./sign-in-appearance";

/** The profile owner keeps ordinary admission and the explicit connection action. */
export interface ProfileSignInProps {
  onSignIn(): void;
  loading: boolean;
}

/** Profile reuses the sign-in artwork in its own inline composition. */
export function ProfileSignIn({
  onSignIn,
  loading,
}: Readonly<ProfileSignInProps>) {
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
            Vos équipes, à vos côtés.
          </Text>
          <Text
            style={[tokens.typography.body, { color: colors.secondaryText }]}
          >
            Connectez-vous pour suivre vos équipes et vos poules, et retrouver
            leurs résultats.
          </Text>
        </View>
        <Button
          label="Se connecter"
          onPress={onSignIn}
          loading={loading}
          trailingIcon={ChevronRight}
          fullWidth
        />
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  invitation: { borderRadius: tokens.radius.invitation },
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
