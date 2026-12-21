export function ShellArt({
  sprite,
  className = "",
}: {
  sprite: "brand" | "planter" | "cat" | "books" | "ivy-left" | "ivy-right";
  className?: string;
}) {
  return (
    <span
      className={`shell-art shell-art--${sprite} ${className}`}
      aria-hidden="true"
      data-shell-art={sprite}
    >
      <img
        src="/images/site-shell/reference-atlas.png"
        width="1536"
        height="1024"
        alt=""
        decoding="async"
      />
    </span>
  );
}
