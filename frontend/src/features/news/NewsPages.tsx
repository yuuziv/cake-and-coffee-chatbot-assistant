import { useQuery } from "@tanstack/react-query";
import { Link, useParams, useSearchParams } from "react-router";
import { PageTitle } from "../../app/PageTitle";
import { PixelIcon } from "../../shared/ui/PixelIcon";
import { ApiError, getJson } from "../../shared/api/http";
import { ArticleContent, NewsImage, NewsTime } from "./ArticleContent";
import { categories, parseDetail, parseFeatured, parsePage, parseSummary, slugPattern, type Article } from "./model";

function NewsCards({ items }: { items: Article[] }) {
  return <ul className="news-card-grid">
    {items.map(({slug,pin,publishedAt,document})=><li key={slug}>
      <Link className="news-card" to={`/news/${slug}`}>
        {document.cover ? <NewsImage image={document.cover} className="news-card-cover"/> :
          <div className="news-card-cover"><img src="/images/cozy-pixel-v2/S08-flower-divider.webp" alt="" loading="lazy"/></div>}
        <div className="news-card-copy">
          <p className="news-meta">{categories[document.category]}{pin!==null && " · Bài ghim"}</p>
          <h3>{document.title}</h3>
          {document.excerpt && <p>{document.excerpt}</p>}
          <span className="news-card-foot"><NewsTime value={publishedAt}/><PixelIcon name="arrow"/></span>
        </div>
      </Link>
    </li>)}
  </ul>;
}

export function NewsFeatured() {
  const query=useQuery({queryKey:["news","featured"],queryFn:({signal})=>getJson("/news/featured",parseFeatured,signal),retry:false,staleTime:0,gcTime:0});
  if (!query.data?.length || query.isError) return null;
  return <section className="news-shell news-featured" aria-labelledby="featured-news-title">
    <header className="news-list-head"><h2 id="featured-news-title">Chuyện nhà Mèo</h2><Link to="/news">Xem bảng tin <PixelIcon name="arrow"/></Link></header>
    <NewsCards items={query.data}/>
  </section>;
}

export function NewsListPage() {
  const [params,setParams]=useSearchParams();
  const category=params.get("loai") ?? "";
  const rawPage=Number(params.get("trang")??1);
  const page=Number.isSafeInteger(rawPage) && rawPage>=1 && rawPage<=10001 ? rawPage-1 : 0;
  const filter=Object.hasOwn(categories,category)?category:"";
  const query=useQuery({queryKey:["news","list",filter,page],retry:false,staleTime:0,gcTime:0,
    queryFn:({signal})=>getJson(`/news?${new URLSearchParams({category:filter,page:String(page)})}`,parsePage(parseSummary),signal)});
  function select(nextCategory:string,nextPage:number) {
    const next = new URLSearchParams();
    if(nextCategory) next.set("loai",nextCategory);
    if(nextPage>0) next.set("trang",String(nextPage+1));
    setParams(next);
  }
  return <section className="news-shell">
    <PageTitle title="Chuyện nhà Mèo"/>
    <header className="news-list-head"><h1 tabIndex={-1} data-route-heading>Chuyện nhà Mèo</h1></header>
    <div className="news-filters" role="group" aria-label="Loại bài viết">
      {[["","Tất cả"],...Object.entries(categories)].map(([key,label])=>
        <button key={key} type="button" aria-pressed={filter===key} onClick={()=>select(key!,0)}>{label}</button>)}
    </div>
    {query.isPending && <p className="news-state" role="status">Đang tải bảng tin…</p>}
    {query.isError && <div className="news-state"><p role="alert">Chưa tải được bảng tin.</p><button type="button" onClick={()=>void query.refetch()}>Thử lại</button></div>}
    {query.data && !query.data.items.length && <p className="news-state">Chưa có bài viết trong mục này.</p>}
    {query.data && !!query.data.items.length && <NewsCards items={query.data.items}/>}
    {(page>0 || query.data?.hasNext) && <nav className="news-pagination" aria-label="Trang bảng tin">
      <button type="button" disabled={!page} onClick={()=>select(filter,page-1)}>Trang trước</button>
      <span>Trang {page+1}</span>
      <button type="button" disabled={!query.data?.hasNext} onClick={()=>select(filter,page+1)}>Trang sau</button>
    </nav>}
  </section>;
}

export function NewsArticlePage() {
  const {slug=""}=useParams();
  const valid=slug.length<=100 && slugPattern.test(slug);
  const query=useQuery({queryKey:["news","article",slug],enabled:valid,retry:false,staleTime:0,gcTime:0,
    queryFn:({signal})=>getJson(`/news/${encodeURIComponent(slug)}`,parseDetail,signal)});
  const missing=!valid || query.error instanceof ApiError && query.error.status===404;
  return <div className="news-shell news-article-shell">
    <PageTitle title={query.data?.document.title || "Bài viết"}/>
    <Link className="news-back" to="/news">← Chuyện nhà Mèo</Link>
    {valid && query.isPending && <p className="news-state" role="status">Đang tải bài viết…</p>}
    {missing && <div className="news-state"><h1 tabIndex={-1} data-route-heading>Bài viết hiện không có</h1></div>}
    {!missing && query.isError && <div className="news-state"><h1 tabIndex={-1} data-route-heading>Chưa tải được bài viết</h1>
      <button type="button" onClick={()=>void query.refetch()}>Thử lại</button></div>}
    {query.data && !query.isError && <ArticleContent document={query.data.document} publishedAt={query.data.publishedAt}/>}
  </div>;
}
