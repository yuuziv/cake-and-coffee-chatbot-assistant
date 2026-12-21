import type { ReactNode } from "react";
import { Link } from "react-router";
import { useQuery } from "@tanstack/react-query";
import { PriceLabel } from "../../shared/ui/PriceLabel";
import { detailQuery } from "../catalog/queries";

import { categories, targetHref, type Block, type Document, type Media, type Metadata, type Run, type Target } from "./model";
import "./news.css";

export const newsMediaUrl = (assetId: string, admin = false) => `/api/v1${admin ? "/backoffice" : ""}/news/media/${assetId}`;
export function NewsImage({ image, admin = false, className }: { image: Media; admin?: boolean; className?: string }) {
  return <figure className={className}>
    <img src={newsMediaUrl(image.assetId, admin)} alt={image.decorative ? "" : image.alt} loading="lazy" decoding="async" />
    {image.caption && <figcaption>{image.caption}</figcaption>}
  </figure>;
}
function ContentLink({ target, preview, children, className }: { target: Target; preview: boolean; children: ReactNode; className?: string }) {
  return preview
    ? <span className={className} title="Liên kết chỉ mở trong bài công khai">{children}</span>
    : <Link className={className} to={targetHref(target)}>{children}</Link>;
}
function Inline({ run, preview }: { run: Run; preview: boolean }) {
  let content: ReactNode=run.text;
  if (run.marks.includes("bold")) content=<strong>{content}</strong>;
  if (run.marks.includes("italic")) content=<em>{content}</em>;
  if (run.marks.includes("underline")) content=<u>{content}</u>;
  return run.target ? <ContentLink target={run.target} preview={preview}>{content}</ContentLink> : content;
}
function ProductReference({ id, preview, layout }: { id:string; preview:boolean; layout:string }) {
  const query=useQuery({...detailQuery(id),queryKey:["news-product",id],retry:false,staleTime:0,gcTime:0});
  if (query.isPending) return <p role="status">Đang tải món…</p>;
  const p = query.data;
  if (!p || query.isError) return <p>Món hiện chưa hiển thị. <ContentLink preview={preview} target={{kind:"route",route:"SHOP"}}>Xem thực đơn</ContentLink></p>;
  const cover=p.images[0];
  const variant=p.variants[0];
  return <aside className="news-product" data-layout={layout}>
    {cover?.url && <img src={cover.url} alt={cover.altText || p.name} loading="lazy" referrerPolicy="no-referrer" />}
    <div><strong>{p.name}</strong>{variant && <><p>{variant.name}</p><PriceLabel basePriceVnd={variant.priceVnd} compact/></>} 
      <ContentLink preview={preview} target={{kind:"product",productId:id}}>Xem món</ContentLink></div>
  </aside>;
}
export function BlockContent({ block, preview = false }: { block: Block; preview?: boolean }) {
  switch (block.type) {
    case "heading": {
      const Tag = block.attrs.level === 2 ? "h2" : block.attrs.level === 3 ? "h3" : "h4";
      return <Tag data-align={block.attrs.align} data-size={block.attrs.size} data-tone={block.attrs.tone}>{block.text}</Tag>;
    }
    case "paragraph": return <p className="news-paragraph" data-align={block.attrs.align} data-size={block.attrs.size} data-line={block.attrs.lineHeight}>
      {block.runs.map((run,index)=><Inline key={index} run={run} preview={preview}/>)}
    </p>;
    case "list": {
      const Tag = block.attrs.kind==="ordered" ? "ol" : "ul";
      return <Tag data-spacing={block.attrs.spacing}>{block.items.map((item,index)=><li key={index}>{item}</li>)}</Tag>;
    }
    case "quote": return <blockquote data-align={block.attrs.align} data-tone={block.attrs.tone}>
      <p>{block.text}</p>{block.attribution && <cite>{block.attribution}</cite>}
    </blockquote>;
    case "image": return block.image ? <div className="news-image" data-width={block.attrs.width} data-align={block.attrs.align}
      data-ratio={block.attrs.ratio} data-fit={block.attrs.fit}><NewsImage image={block.image} admin={preview}/></div> : null;
    case "gallery": return <div className="news-gallery" data-columns={block.attrs.columns} data-ratio={block.attrs.ratio}>
      {block.images.map((image,index)=><NewsImage key={`${image.assetId}:${index}`} image={image} admin={preview}/>)}
    </div>;
    case "button": return <div data-align={block.attrs.align}><ContentLink preview={preview} className={`news-cta news-cta--${block.attrs.style} news-cta--${block.attrs.size}`} target={block.target}>{block.label}</ContentLink></div>;
    case "product": return block.productId ? <ProductReference id={block.productId} preview={preview} layout={block.attrs.layout}/> : null;
    case "divider": return <hr className="news-divider" data-style={block.attrs.style}/>;
    case "spacer": return <div className="news-spacer" data-height={block.attrs.size} aria-hidden="true"/>;
    case "columns": return <div className="news-columns" data-ratio={block.attrs.ratio}>
      {block.columns.map((column,index)=><div key={index}>{column.map(child=><BlockContent key={child.id} block={child} preview={preview}/>)}</div>)}
    </div>;
  }
}
const time = new Intl.DateTimeFormat("vi-VN",{dateStyle:"medium",timeStyle:"short",timeZone:"Asia/Ho_Chi_Minh"});
export function NewsTime({ value }: {value:string}) {return <time dateTime={value}>{time.format(new Date(value))}</time>;}
export function ArticleHeader({ document, publishedAt, preview=false }: { document:Metadata; publishedAt?:string; preview?:boolean }) {
  const Heading=preview?"h2":"h1";
  return <header className="news-article-header">
    <p className="news-meta">{categories[document.category]}{publishedAt && <> · <NewsTime value={publishedAt}/></>}</p>
    <Heading tabIndex={preview?undefined:-1} data-route-heading={preview?undefined:true}>{document.title || "Bài chưa đặt tên"}</Heading>
    {document.excerpt && <p className="news-excerpt">{document.excerpt}</p>}
    {document.cover && <NewsImage image={document.cover} admin={preview} className="news-article-cover"/>}
  </header>;
}
export function ArticleContent({ document, publishedAt, preview = false }: {document:Document;publishedAt?:string;preview?:boolean}) {
  return <article className="news-article">
    <ArticleHeader document={document} preview={preview} {...(publishedAt ? {publishedAt} : {})}/>
    <div className="news-document">{document.blocks.map(block=><BlockContent key={block.id} block={block} preview={preview}/>)}</div>
  </article>;
}
