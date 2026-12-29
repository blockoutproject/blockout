import { PageHeader } from "@/shared/components/page-header";

export function MappingHeader({
  title = "Mapping des poules",
  subtitle,
}: Readonly<{ title?: string; subtitle?: string }>) {
  return <PageHeader title={title} subtitle={subtitle} />;
}
