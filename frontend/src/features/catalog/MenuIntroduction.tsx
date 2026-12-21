/** Decorative recipe-book art is deliberately independent of catalog data. */
export function MenuIntroduction() {
  return (
    <section className="menu-introduction" aria-labelledby="menu-title">
      <div className="menu-introduction__inner">
        <div className="menu-introduction__book" aria-hidden="true">
          <img className="menu-introduction__botanicals" src="/images/menu-pixel/decor-left-corner.webp" alt="" width="280" height="146" />
          <img className="menu-introduction__notebook" src="/images/menu-pixel/menu-notebook.webp" alt="" width="246" height="280" fetchPriority="high" />
        </div>
        <div className="menu-introduction__copy">
          <div className="menu-cat-divider" aria-hidden="true"><span /><i /><img src="/images/menu-pixel/cat-medallion.svg" alt="" width="42" height="34" /><i /><span /></div>
          <h1 id="menu-title" data-route-heading tabIndex={-1}>Thực đơn nhà mình</h1>
          <p>Cà phê, trà và bánh ngọt tại Cake &amp; Coffee.</p>
          <img className="menu-introduction__flowers" src="/images/menu-pixel/ivy-center.webp" alt="" width="300" height="60" aria-hidden="true" />
        </div>
        <div className="menu-introduction__treats" aria-hidden="true">
          <img className="menu-introduction__botanicals" src="/images/menu-pixel/decor-right-corner.webp" alt="" width="280" height="148" />
          <img className="menu-introduction__cup" src="/images/menu-pixel/item-cafe-latte.webp" alt="" width="155" height="123" />
          <img className="menu-introduction__slice" src="/images/menu-pixel/item-strawberry-slice.webp" alt="" width="163" height="126" />
        </div>
      </div>
    </section>
  );
}
