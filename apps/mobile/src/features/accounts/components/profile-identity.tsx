import { IdentityJunction } from "@/shared/components/identity-junction";
import type { ReactNode } from "react";
import { StyleSheet, Text, View, useWindowDimensions } from "react-native";
import type { AccountResponse } from "../../../../.generated/schemas/index.zod";
import { Image } from "expo-image";
import { useNativeImageLifecycle } from "@/shared/images/use-native-image-lifecycle";
import { ImageFallback } from "@/shared/components/image-fallback";
import { LogoSkeleton } from "@/shared/components/skeleton";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import type { useProfilePhoto } from "../api/use-profile-editing";

/** The overview supplies its authorized identity and optional private photo. */
export interface ProfileIdentityProps {
  account: AccountResponse;
  photo: Pick<ReturnType<typeof useProfilePhoto>, "data" | "isFetching">;
  proStatus?: ReactNode;
}

/** The same neutral identity and rounded page transition remain in place while the portrait loads. */
function Identity({ children }: Readonly<{ children: ReactNode }>) {
  const { colors } = useTheme();
  return (
    <View style={{ backgroundImage: colors.identityGradient }}>
      <View style={styles.identity}>{children}</View>
      <IdentityJunction />
    </View>
  );
}

/** Photo availability never gates the account details or membership status. */
export function ProfileIdentity({
  account,
  photo,
  proStatus,
}: Readonly<ProfileIdentityProps>) {
  const { colors } = useTheme();
  return (
    <Identity>
      <ProfilePortrait account={account} photo={photo} />
      <View style={styles.details}>
        <View style={styles.copy}>
          <Text style={[styles.name, { color: colors.text }]}>
            {account.username}
          </Text>
          <Text style={[styles.email, { color: colors.secondaryText }]}>
            {account.email}
          </Text>
        </View>
        {proStatus}
      </View>
    </Identity>
  );
}

/** Keep the portrait slot covered until the native image is ready. */
function ProfilePortrait({
  account,
  photo,
}: Readonly<Pick<ProfileIdentityProps, "account" | "photo">>) {
  const uri = account.hasPhoto ? (photo.data ?? undefined) : undefined;
  const label = "Photo de profil";
  const { colors } = useTheme();
  const image = useNativeImageLifecycle(uri);
  const pending = uri
    ? image.status === "pending"
    : account.hasPhoto && photo.isFetching;
  return (
    <View
      style={[styles.portrait, { backgroundColor: colors.mediaPlaceholder }]}
    >
      {uri && image.status !== "failed" ? (
        <Image
          key={image.attemptKey}
          accessible
          accessibilityRole="image"
          accessibilityLabel={label}
          accessibilityState={{ busy: pending }}
          source={{ uri }}
          cachePolicy="none"
          contentFit="cover"
          style={StyleSheet.absoluteFill}
          onDisplay={image.onDisplay}
          onError={image.onError}
        />
      ) : (
        !pending && (
          <ImageFallback
            label={
              account.hasPhoto
                ? "Photo de profil indisponible"
                : "Photo de profil absente"
            }
          />
        )
      )}
      {pending && (
        <View
          pointerEvents="none"
          accessible={!uri}
          accessibilityRole={!uri ? "image" : undefined}
          accessibilityLabel={!uri ? label : undefined}
          accessibilityState={{ busy: true }}
          style={[
            StyleSheet.absoluteFill,
            { backgroundColor: colors.skeleton },
          ]}
        />
      )}
    </View>
  );
}

export function ProfileIdentitySkeleton() {
  const { fontScale } = useWindowDimensions();
  return (
    <Identity>
      <LogoSkeleton size={tokens.size.media.portrait} />
      <View style={styles.copy}>
        <TextSkeleton role="heading" width={142 * fontScale} />
        <TextSkeleton role="body" width={132 * fontScale} />
      </View>
    </Identity>
  );
}

const styles = StyleSheet.create({
  identity: {
    alignItems: "center",
    gap: tokens.spacing.md,
    paddingHorizontal: tokens.spacing.screen,
    paddingTop: tokens.spacing.lg,
    paddingBottom: tokens.layout.identity.gap,
  },
  portrait: {
    alignItems: "center",
    justifyContent: "center",
    width: tokens.size.media.portrait,
    height: tokens.size.media.portrait,
    borderRadius: tokens.radius.full,
    overflow: "hidden",
  },
  details: { alignItems: "center", gap: tokens.spacing.sm },
  copy: { alignItems: "center", gap: tokens.spacing.xs },
  name: { ...tokens.typography.profileName, textAlign: "center" },
  email: { ...tokens.typography.profileEmail, textAlign: "center" },
});
