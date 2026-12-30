import { Globe, Mail, Phone } from "lucide-react-native";
import { Text } from "react-native";
import type { ClubDetailResponse } from "../../../../.generated/schemas/index.zod";
import { EntrySection } from "@/shared/components/entry-group";
import { RevealSection } from "@/shared/components/section-content-reveal";
import { safeWebsite } from "@/shared/native/safe-website";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { ClubLocation } from "./club-location";
import { ContactLink, phoneDestination } from "./contact-link";

export function ClubInformation({
  detail,
}: Readonly<{ detail: ClubDetailResponse }>) {
  const { colors } = useTheme();
  const { website, email, phone } = detail.contacts;
  return (
    <>
      <RevealSection sectionKey="contacts">
        <EntrySection title="Coordonnées">
          {website && (
            <ContactLink
              label="Site web"
              value={website}
              destination={safeWebsite(website)}
              icon={Globe}
            />
          )}
          {email && (
            <ContactLink
              label="E-mail du club"
              value={email}
              destination={`mailto:${encodeURIComponent(email)}`}
              icon={Mail}
            />
          )}
          {phone && (
            <ContactLink
              label="Téléphone"
              value={phone}
              destination={phoneDestination(phone)}
              icon={Phone}
            />
          )}
          {!website && !email && !phone && (
            <Text
              style={[tokens.typography.body, { color: colors.secondaryText }]}
            >
              Aucune coordonnée disponible
            </Text>
          )}
        </EntrySection>
      </RevealSection>
      <ClubLocation detail={detail} />
    </>
  );
}
