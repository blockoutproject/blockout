import type { ReactElement } from "react";
import { Page } from "@/shared/components/page";
import { PageHeader } from "@/shared/components/page-header";
import { PageReadState } from "@/shared/components/page-read-state";
import { ErrorState } from "@/shared/components/state-card";
import { useOperationalAdmission } from "../queries/use-access-admission";

/** Mount private reads only with current admission and a valid destination.
 * The stack and each destination still enforce their own action grants.
 */
export function OperationalRoute({
  title,
  children,
}: Readonly<{ title: string; children: ReactElement | null }>) {
  const admitted = useOperationalAdmission();
  if (admitted && children) {
    return children;
  }
  return (
    <Page header={<PageHeader title={title} />}>
      <PageReadState>
        <ErrorState />
      </PageReadState>
    </Page>
  );
}
