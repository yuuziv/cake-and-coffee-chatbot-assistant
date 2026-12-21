import { useEffect, useRef } from "react";
import { Link } from "react-router";
import { PixelIcon } from "../../shared/ui/PixelIcon";

/** Decoration only. Product media and all commerce remain server owned. */
export function PixelCafeHero({ homepage = false }: { homepage?: boolean }) {
  const scene = useRef<HTMLElement>(null);
  useEffect(() => {
    const element = scene.current;
    if (!element || !window.matchMedia) return;
    const reduced = window.matchMedia("(prefers-reduced-motion: reduce)");
    const pointer = window.matchMedia("(hover: hover) and (pointer: fine)");
    let visible = false;
    let frame = 0;
    let x = 0;
    let y = 0;
    const reset = () => {
      cancelAnimationFrame(frame);
      frame = 0;
      element.style.setProperty("--scene-x", "0px");
      element.style.setProperty("--scene-y", "0px");
    };
    const sync = () => {
      const active = visible && !document.hidden && !reduced.matches;
      element.dataset.motion = active ? "on" : "off";
      if (!active || !pointer.matches) reset();
    };
    const move = (event: PointerEvent) => {
      if (element.dataset.motion !== "on" || !pointer.matches) return;
      const bounds = element.getBoundingClientRect();
      x = ((event.clientX - bounds.left) / bounds.width - 0.5) * 12;
      y = ((event.clientY - bounds.top) / bounds.height - 0.5) * 6;
      if (frame) return;
      frame = requestAnimationFrame(() => {
        element.style.setProperty("--scene-x", `${x}px`);
        element.style.setProperty("--scene-y", `${y}px`);
        frame = 0;
      });
    };
    const observer = new IntersectionObserver(([entry]) => {
      visible = entry?.isIntersecting ?? false;
      sync();
    });
    observer.observe(element);
    reduced.addEventListener("change", sync);
    pointer.addEventListener("change", sync);
    document.addEventListener("visibilitychange", sync);
    element.addEventListener("pointermove", move);
    element.addEventListener("pointerleave", reset);
    return () => {
      observer.disconnect();
      reduced.removeEventListener("change", sync);
      pointer.removeEventListener("change", sync);
      document.removeEventListener("visibilitychange", sync);
      element.removeEventListener("pointermove", move);
      element.removeEventListener("pointerleave", reset);
      reset();
    };
  }, []);

  return (
    <section ref={scene} className={`pixel-cafe-hero${homepage ? " pixel-cafe-hero--home" : ""}`} id={homepage ? "khong-gian" : undefined} data-motion="off" aria-labelledby={homepage ? "home-title" : "menu-title"}>
      <div className="pixel-scene" aria-hidden="true"><div className="pixel-scene-canvas">
        <img className="pixel-scene__far" src="/images/pixel-cafe/approved-far.webp" alt="" width="2172" height="724" fetchPriority="high" />
        <div className="pixel-scene__middle">
          <img src="/images/pixel-cafe/approved-cafe-layer.webp" alt="" width="2172" height="724" />
          <span className="pixel-scene__cat" />
          <span className="pixel-scene__steam"><i /><i /><i /></span>
          <span className="pixel-scene__light pixel-scene__light--1" />
          <span className="pixel-scene__light pixel-scene__light--2" />
          <span className="pixel-scene__light pixel-scene__light--3" />
        </div>
        <img className="pixel-scene__foreground" src="/images/pixel-cafe/approved-foreground.webp" alt="" width="1536" height="1024" />
        <div className="pixel-scene__leaves">
          {Array.from({ length: 6 }, (_, index) => <span key={index} className={`pixel-leaf pixel-leaf--${index}`} />)}
        </div>
      </div></div>
      <div className="pixel-hero-copy container">
        {homepage ? <>
          <img className="home-hero-ornament" src="/images/homepage/ornament.svg" alt="" width="310" height="30" />
          <p className="home-subtitle">Một góc nhỏ, một chút thân quen</p>
          <h1 id="home-title" data-route-heading tabIndex={-1}>Một góc nhỏ cho <br />những buổi chiều <br />dịu dàng.</h1>
          <p className="home-description">Thưởng thức những ly cà phê được pha chế thủ công,<br className="desktop-break" /> những chiếc bánh ngọt và tận hưởng không gian<br className="desktop-break" /> yên bình, ấm cúng như một góc quen thuộc.</p>
          <div className="home-hero-actions"><Link to="/shop"><PixelIcon name="cup" />Khám phá thực đơn <PixelIcon name="arrow" /></Link><Link to="/shop?type=FINISHED_STOCK_CAKE"><img src="/images/homepage/cake.svg" alt="" width="22" height="22" />Khám phá bánh ngọt</Link></div>
        </> : <>
        <p className="pixel-hero-kicker"><span aria-hidden="true">✦</span> MỘT CHÚT ĐẮNG · MỘT CHÚT NGỌT</p>
        <h1 id="menu-title" data-route-heading tabIndex={-1}>Thực đơn{" "}<br />nhà mình.</h1>
        <p>Cà phê, trà thơm và bánh ngọt.<br />Chọn một chút dịu dàng cho hôm nay.</p>
        <a className="pixel-hero-link" href="#thuc-don">Khám phá các món <span aria-hidden="true">↓</span></a>
        </>}
      </div>
    </section>
  );
}
