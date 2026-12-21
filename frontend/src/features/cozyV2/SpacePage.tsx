import { Art, Frame, Title, Paper, BackShop } from "./Art";
export function SpacePage() {
  return (
    <Frame page={10}>
      <Title
        text="Một góc nhỏ để thảnh thơi"
        art="A10-title-divider"
        subtitle="Chậm lại một chút, nhâm nhi một chút."
      />
      <div className="cozy-v2-mosaic">
        <figure>
          <Art id="A10-window-seating" eager />
          <figcaption>Ảnh minh họa không gian</figcaption>
        </figure>
        <figure>
          <Art id="A10-reading-nook" eager />
          <figcaption>Ảnh minh họa góc đọc sách</figcaption>
        </figure>
        <figure>
          <Art id="A10-cafe-counter" eager />
          <figcaption>Ảnh minh họa quầy cà phê</figcaption>
        </figure>
      </div>
      <div className="cozy-v2-space-cards">
        {[
          [
            "I01-window",
            "Góc bên cửa sổ",
            "Một khoảng nghỉ bên ánh sáng dịu dàng.",
          ],
          [
            "I02-books",
            "Một cuốn sách hay",
            "Thêm một trang sách, thêm một chút bình yên.",
          ],
          [
            "I03-cup",
            "Cà phê và chuyện nhỏ",
            "Khám phá món bạn yêu thích trên thực đơn.",
          ],
        ].map(([id, title, text]) => (
          <Paper kind="gallery" key={id}>
            <Art id={id!} />
            <div>
              <h2>{title}</h2>
              <p>{text}</p>
            </div>
          </Paper>
        ))}
      </div>
      <p className="cozy-v2-space-disclosure">
        Minh họa ý tưởng; không phải ảnh chụp hay cam kết về cơ sở thực tế.
      </p>
      <div className="cozy-v2-actions">
        <span>Hẹn bạn một buổi chiều dịu dàng</span>
        <BackShop />
      </div>
    </Frame>
  );
}
