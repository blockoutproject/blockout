import { PersonalTabs } from "../components/personal-tabs";

const tabs = [
  { id: "team", label: "Équipes" },
  { id: "pool", label: "Poules" },
] as const;

export function FollowingScreen() {
  return <PersonalTabs tabs={tabs} />;
}
