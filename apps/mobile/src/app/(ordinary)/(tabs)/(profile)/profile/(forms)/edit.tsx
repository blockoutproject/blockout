import { useAccessAdmission } from "@/features/access/queries/use-access-admission";
import { BottomContentInsetContext } from "@/shared/components/bottom-content-inset";
import { ProfileEditScreen } from "@/features/accounts/screens/profile-edit-screen";

/** Ordinary stack destination keeps profile drafts outside the account overview. */
export default function ProfileEditRoute() {
  return (
    <BottomContentInsetContext value={0}>
      <ProfileEditScreen admitted={useAccessAdmission().ordinary} />
    </BottomContentInsetContext>
  );
}
