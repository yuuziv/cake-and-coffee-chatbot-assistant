import { useQuery } from "@tanstack/react-query";
import { Link, useSearchParams } from "react-router";
import { detailQuery } from "../catalog/queries";
import { isUuid } from "../../shared/lib/uuid";
import { CatalogRead } from "../backoffice/Operations";
import { Money, Notice, PageTitle, Panel } from "../backoffice/ui";

export function CopilotCatalog() {
  const [params]=useSearchParams();
  const id=params.get("mon")??"";
  const product=useQuery({...detailQuery(id),retry:false});
  if(!isUuid(id))return <CatalogRead/>;
  return <>
    <PageTitle title="Chi tiết món"/>
    <Link to="/backoffice/copilot-menu">Về thực đơn</Link>
    {product.isPending&&<p role="status">Đang tải món…</p>}
    <Notice error={product.error}/>
    {product.data&&!product.error&&<Panel title={product.data.name}>
      {product.data.description&&<p>{product.data.description}</p>}
      <p>Giá gốc trước tùy chọn</p>
      <ul>{product.data.variants.map(variant=><li key={variant.id}>{variant.name} · <Money value={variant.priceVnd}/></li>)}</ul>
    </Panel>}
  </>;
}
