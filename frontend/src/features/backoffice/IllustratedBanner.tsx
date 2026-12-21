import type { ReactNode } from "react";
import { PageTitle } from "./ui";

export function IllustratedBanner({ title, image, children }: {
  title: string;
  image: string;
  children?: ReactNode;
}) {
  return (
    <div className="bo-illustrated-banner">
      <PageTitle title={title}>{children}</PageTitle>
      <img src={`/images/cozy-backoffice/${image}`} alt="" />
    </div>
  );
}
