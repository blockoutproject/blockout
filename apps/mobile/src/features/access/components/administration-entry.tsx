import { Link } from "expo-router";
import {
  Funnel,
  Megaphone,
  Play,
  Settings,
  Smartphone,
  Trophy,
} from "lucide-react-native";
import { EntrySection } from "@/shared/components/entry-group";
import { EntryRow } from "@/shared/components/entry-row";
import { useAdministrationCapabilities } from "../api/use-administration-capabilities";
import { canReadDivisions } from "../division-catalog-access";

/** Profile links directly to each currently granted destination; each destination still requires its owning current capability. */
export function AdministrationEntry() {
  const { permissions, hasCommands } = useAdministrationCapabilities();
  const canModerate = permissions?.moderateStreamLinks === true;
  const canManageAnnouncements = permissions?.manageAnnouncements === true;
  if (!hasCommands && !canModerate && !canManageAnnouncements) {
    return null;
  }

  return (
    <EntrySection title="Administration">
      {canReadDivisions(permissions) && (
        <Link href="/administration/divisions" asChild>
          <EntryRow label="Divisions" icon={Trophy} disclosure />
        </Link>
      )}
      {permissions?.manageSportingClassification === true && (
        <Link href="/administration/mapping" asChild>
          <EntryRow label="Mapping des poules" icon={Funnel} disclosure />
        </Link>
      )}
      {canModerate && (
        <Link href="/administration/stream-links" asChild>
          <EntryRow label="Liens vidéo" icon={Play} disclosure />
        </Link>
      )}
      {canManageAnnouncements && (
        <Link href="/administration/announcements" asChild>
          <EntryRow label="Annonces" icon={Megaphone} disclosure />
        </Link>
      )}
      {permissions?.manageCollection === true && (
        <Link href="/collection" asChild>
          <EntryRow label="Collectes" icon={Funnel} disclosure />
        </Link>
      )}
      {permissions?.manageMaintenance === true && (
        <Link href="/administration/maintenance" asChild>
          <EntryRow label="Maintenance" icon={Settings} disclosure />
        </Link>
      )}
      {permissions?.manageApplicationVersions === true && (
        <Link href="/administration/application-versions" asChild>
          <EntryRow label="Versions minimales" icon={Smartphone} disclosure />
        </Link>
      )}
    </EntrySection>
  );
}
