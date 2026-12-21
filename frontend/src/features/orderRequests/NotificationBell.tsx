import { useEffect, useId, useRef, useState } from "react";
import { useInfiniteQuery, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link } from "react-router";
import { getJson, requestJson } from "../../shared/api/http";
import { csrf } from "../../shared/session/api";
import { useSession } from "../../shared/session/sessionContext";
import { useBoundaryEpoch } from "../backoffice/hooks";
import { ShellIcon } from "../../app/ShellIcon";
import { Stamp } from "../backoffice/ui";
import { noticeHref, noticeLabel, parseNotifications } from "./journeyApi";
import "./notifications.css";

const pageSize = 20;
const maxPage = 10000;
const filters = [["all", "Tất cả"], ["unread", "Chưa đọc"]] as const;
type Feed = ReturnType<typeof parseNotifications>;
type Notice = Feed["items"][number];

function fetchFeed(page: number, signal: AbortSignal) {
  return getJson(`/customer/notifications?page=${page}`, parseNotifications, signal);
}

function nextPage(feed: Feed, page: number) {
  return feed.items.length === pageSize && page < maxPage ? page + 1 : undefined;
}

async function fetchUnreadPage(start: number, signal: AbortSignal) {
  // The API provides the total unread count but only paginates the full feed.
  let page: number | undefined = start;
  while (page !== undefined) {
    const feed = await fetchFeed(page, signal);
    const items = feed.items.filter(item => !item.read);
    const next = nextPage(feed, page);
    if (items.length || !feed.unread || next === undefined) {
      return { items, next, unread: feed.unread };
    }
    page = next;
  }
  return { items: [], next: undefined, unread: 0 };
}

const iconPaths = {
  bell: "M5 17h14l-2-3V9a5 5 0 0 0-10 0v5zm5 3a2 2 0 0 0 4 0",
  order: "M6 3h12v18l-3-2-3 2-3-2-3 2zm3 5h6m-6 4h6",
  delivery: "M3 5h12v12H3zm12 5h4l3 4v3h-7M9 19a2 2 0 1 1-4 0 2 2 0 0 1 4 0zm11 0a2 2 0 1 1-4 0 2 2 0 0 1 4 0z",
  booking: "M4 6h16v14H4zm0 5h16M8 3v5m8-5v5m-7 7 2 2 4-4",
  payment: "M3 6h18v12H3zm0 4h18m-14 4h3",
  check: "m5 12 4 4 10-10",
} as const;

function NoticeIcon({ name }: { name: keyof typeof iconPaths }) {
  return <svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor"
    strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" focusable="false">
    <path d={iconPaths[name]} />
  </svg>;
}

const noticeKinds = {
  request: { icon: "order", label: "Đơn hàng" },
  delivery: { icon: "delivery", label: "Đơn giao hàng" },
  booking: { icon: "booking", label: "Đặt bàn" },
} as const;

const noticeDescriptions: Record<string, string> = {
  QUOTED: "Xem phí giao hàng và thời hạn trong chi tiết đơn.",
  NEEDS_ADDRESS: "Quán cần thêm thông tin để kiểm tra địa chỉ giao.",
  WAITING_PAYMENT: "Xem thông tin thanh toán trong chi tiết đơn.",
  READY_FOR_PICKUP: "Món đã được chuẩn bị để nhận tại quầy.",
  OFFER_EXPIRED: "Báo phí trước đó đã hết thời hạn xác nhận.",
};

function NoticeRow({ item, openNotice }: { item: Notice; openNotice: (item: Notice) => void }) {
  const kind = noticeKinds[item.kind];
  const icon = item.event === "WAITING_PAYMENT" || item.event === "PAYMENT_CONFIRMED" ? "payment" : kind.icon;
  return <li>
    <Link className="notification-row" data-unread={!item.read} to={noticeHref(item.kind, item.journeyId)}
      onClick={event => {
        if (!event.ctrlKey && !event.metaKey && !event.shiftKey && !event.altKey) openNotice(item);
      }}>
      <span className="notification-row-icon"><NoticeIcon name={icon} /></span>
      <span className="notification-row-content">
        <strong>{noticeLabel(item.event)}</strong>
        <span>{noticeDescriptions[item.event] ?? `Cập nhật cho ${kind.label.toLowerCase()}`} · #{item.journeyId.slice(0, 8)}</span>
        <time dateTime={item.createdAt}><Stamp value={item.createdAt} /></time>
      </span>
      {!item.read && <span className="notification-unread-dot" role="img" aria-label="Chưa đọc" />}
    </Link>
  </li>;
}

export function NotificationBell() {
  const session = useSession();
  const epoch = useBoundaryEpoch();
  const customerId = session.identity?.id;
  if (!customerId || !session.identity?.roles.includes("CUSTOMER") ||
    !session.identity.permissions.includes("ORDER_OWN_READ")) return null;
  return <Bell key={`${customerId}:${epoch}`} owner={customerId} epoch={epoch} />;
}

function Bell({ owner, epoch }: { owner: string; epoch: number }) {
  const { boundary } = useSession();
  const client = useQueryClient();
  const [open, setOpen] = useState(false);
  const [filter, setFilter] = useState<(typeof filters)[number][0]>("all");
  const [page, setPage] = useState(0);
  const [notice, setNotice] = useState("");
  const [writeError, setWriteError] = useState("");
  const [markingAll, setMarkingAll] = useState(false);
  const newest = useRef<string | null>(null);
  const root = useRef<HTMLDivElement>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  const title = useRef<HTMLHeadingElement>(null);
  const scrollArea = useRef<HTMLDivElement>(null);
  const panelId = useId();
  const key = ["customer-notifications", owner, epoch];
  const first = useQuery({
    queryKey: [...key, 0],
    queryFn: ({ signal }) => fetchFeed(0, signal),
    retry: false, gcTime: 0,
    refetchInterval: query => query.state.error ? 20000 : 7500,
    refetchIntervalInBackground: false,
  });
  const later = useQuery({
    queryKey: [...key, "page", page],
    queryFn: ({ signal }) => fetchFeed(page, signal),
    enabled: open && filter === "all" && page > 0,
    retry: false, gcTime: 0,
    refetchInterval: query => query.state.error ? 20000 : 7500,
    refetchIntervalInBackground: false,
  });
  const unread = first.data?.unread;
  const showUnread = open && filter === "unread" && !!unread;
  const unreadFeed = useInfiniteQuery({
    queryKey: [...key, "unread", showUnread, unread, first.data?.items[0]?.id],
    queryFn: ({ pageParam, signal }) => fetchUnreadPage(pageParam, signal),
    initialPageParam: 0,
    getNextPageParam: (last, pages) =>
      pages.reduce((count, result) => count + result.items.length, 0) < last.unread ? last.next : undefined,
    enabled: showUnread,
    retry: false, gcTime: 0,
  });
  const allFeed = page === 0 ? first : later;
  const current = filter === "unread" && unread ? unreadFeed : filter === "unread" ? first : allFeed;
  const items = filter === "unread"
    ? unread ? [...new Map(unreadFeed.data?.pages.flatMap(result => result.items).map(item => [item.id, item])).values()] : []
    : allFeed.data?.items ?? [];
  const hasNext = !!allFeed.data && nextPage(allFeed.data, page) !== undefined;

  useEffect(() => {
    if (!first.data) return;
    const item = first.data.items[0];
    if (!item) {
      newest.current ??= "0";
      return;
    }
    if (newest.current === null) {
      newest.current = item.id;
      return;
    }
    if (BigInt(item.id) <= BigInt(newest.current)) return;
    const timer = window.setTimeout(() => {
      newest.current = item.id;
      if (!item.read) setNotice(noticeLabel(item.event) ?? "");
    }, 0);
    return () => window.clearTimeout(timer);
  }, [first.data]);

  useEffect(() => {
    if (!notice) return;
    const timer = window.setTimeout(() => setNotice(""), 4000);
    return () => window.clearTimeout(timer);
  }, [notice]);

  useEffect(() => {
    if (!open) return;
    title.current?.focus();
    function dismissOutside(event: Event) {
      if (event.target instanceof Node && !root.current?.contains(event.target)) setOpen(false);
    }
    function dismissOnEscape(event: KeyboardEvent) {
      if (event.key !== "Escape" || event.defaultPrevented) return;
      event.preventDefault();
      setOpen(false);
      trigger.current?.focus();
    }
    document.addEventListener("pointerdown", dismissOutside);
    document.addEventListener("focusin", dismissOutside);
    document.addEventListener("keydown", dismissOnEscape);
    return () => {
      document.removeEventListener("pointerdown", dismissOutside);
      document.removeEventListener("focusin", dismissOutside);
      document.removeEventListener("keydown", dismissOnEscape);
    };
  }, [open]);

  async function mark(id?: string) {
    const controller = new AbortController();
    const off = boundary.subscribe(() => controller.abort());
    if (!id) setMarkingAll(true);
    setWriteError("");
    try {
      const token = await csrf(controller.signal);
      if (boundary.epoch !== epoch || boundary.owner !== owner) return;
      await requestJson(`/customer/notifications/read${id ? `?id=${id}` : ""}`, () => null, controller.signal,
        { method: "POST", csrf: token, expectedStatus: [204] });
      if (boundary.epoch === epoch) await client.invalidateQueries({ queryKey: key });
    } catch {
      if (!controller.signal.aborted) setWriteError("Chưa đánh dấu đã đọc. Vui lòng thử lại.");
    } finally {
      off();
      if (!id && !controller.signal.aborted) setMarkingAll(false);
    }
  }

  function changePage(next: number) {
    setPage(next);
    if (scrollArea.current) scrollArea.current.scrollTop = 0;
  }

  function closeAndFocus() {
    setOpen(false);
    trigger.current?.focus();
  }

  return <div ref={root} className="journey-notifications">
    <button ref={trigger} type="button" className="notification-trigger" aria-expanded={open}
      aria-controls={open ? panelId : undefined}
      aria-label={unread ? `Thông báo (${unread} chưa đọc)` : "Thông báo"}
      onClick={() => setOpen(!open)}>
      <ShellIcon name="bell" />
      {!!unread && <span className="notification-count" aria-hidden="true">{unread > 99 ? "99+" : unread}</span>}
    </button>
    {notice && <span className={open ? "sr-only" : "notification-toast"} role="status">{notice}</span>}
    {open && <section id={panelId} className="notification-panel" aria-labelledby={`${panelId}-title`}>
      <header className="notification-header">
        <h2 ref={title} id={`${panelId}-title`} tabIndex={-1}>Thông báo</h2>
        <button type="button" className="notification-mark-all" aria-disabled={!unread || markingAll}
          onClick={() => { if (unread && !markingAll) void mark(); }}>
          <NoticeIcon name="check" />{markingAll ? "Đang đánh dấu…" : "Đánh dấu tất cả đã đọc"}
        </button>
        <div className="notification-filters" role="group" aria-label="Lọc thông báo">
          {filters.map(([value, label]) => (
            <button key={value} type="button" aria-pressed={filter === value} onClick={() => {
              setFilter(value);
              changePage(0);
            }}>{label}</button>
          ))}
        </div>
      </header>
      <div className="notification-body" ref={scrollArea}>
        {writeError && <p className="notification-error" role="alert">{writeError}</p>}
        {current.isPending && <p className="notification-message" role="status">Đang tải thông báo…</p>}
        {current.isError && <div className="notification-message">
          <p className="notification-error" role="alert">Chưa tải được thông báo.</p>
          <button type="button" className="notification-text-button" onClick={() => {
            title.current?.focus({ preventScroll: true });
            if (filter === "unread" && unreadFeed.isFetchNextPageError) void unreadFeed.fetchNextPage();
            else void current.refetch();
          }}>Thử lại</button>
        </div>}
        {current.isSuccess && !items.length && <div className="notification-message">
          <span className="notification-row-icon"><NoticeIcon name="bell" /></span>
          <p>{filter === "unread" ? "Bạn đã đọc hết thông báo." : "Bạn chưa có thông báo."}</p>
        </div>}
        {!!items.length && <ul className="notification-list">
          {items.map(item => <NoticeRow key={item.id} item={item} openNotice={value => {
            if (!value.read) void mark(value.id);
            closeAndFocus();
          }} />)}
        </ul>}
      </div>
      {filter === "all" && (page > 0 || hasNext) && (
        <nav className="notification-footer" aria-label="Trang thông báo">
          <button type="button" className="notification-text-button" aria-disabled={page === 0}
            onClick={() => { if (page > 0) changePage(page - 1); }}>Trang trước</button>
          <span>Trang {page + 1}</span>
          <button type="button" className="notification-text-button" aria-disabled={!hasNext}
            onClick={() => { if (hasNext) changePage(page + 1); }}>Trang sau</button>
        </nav>
      )}
      {filter === "unread" && unreadFeed.hasNextPage && <div className="notification-footer notification-footer--more">
        <button type="button" className="notification-text-button" aria-disabled={unreadFeed.isFetchingNextPage}
          onClick={() => { if (!unreadFeed.isFetchingNextPage) void unreadFeed.fetchNextPage(); }}>
          {unreadFeed.isFetchingNextPage ? "Đang tải thêm…" : "Tải thêm thông báo chưa đọc"}
        </button>
      </div>}
    </section>}
  </div>;
}
