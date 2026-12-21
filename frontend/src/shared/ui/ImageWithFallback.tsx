import { useState, type ComponentProps } from "react";

type Props = Omit<ComponentProps<"img">, "src" | "alt"> & {
  src?: string | null;
  alt: string;
  illustration?: { src: string; width: number; height: number };
};

export function ImageWithFallback({
  src,
  alt,
  className = "",
  illustration = { src: "/images/homepage/brand-emblem.webp", width: 256, height: 148 },
  ...props
}: Props) {
  const [failedSource, setFailedSource] = useState<string | null>(null);
  return (
    <div className={`image-frame ${className}`}>
      {src && src !== failedSource ? (
        <img
          {...props}
          src={src}
          alt={alt}
          onError={() => setFailedSource(src)}
        />
      ) : (
        <div
          className="image-fallback"
          role="img"
          aria-label={
            alt
              ? `${alt} — chưa có hình ảnh. Hình ảnh đang được chuẩn bị. Minh họa trang trí, không phải ảnh sản phẩm`
              : "Hình ảnh đang được chuẩn bị. Minh họa trang trí, không phải ảnh sản phẩm"
          }
        >
          <img className="image-fallback__illustration" src={illustration.src} alt="" aria-hidden="true" width={illustration.width} height={illustration.height} loading={props.loading ?? "lazy"} decoding="async" />
          <span className="image-fallback__caption" aria-hidden="true"><strong>Ảnh minh họa</strong><span>Hình ảnh đang được chuẩn bị</span></span>
        </div>
      )}
    </div>
  );
}
