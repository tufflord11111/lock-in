import { useEffect, useState } from "react";

/** L.White's sprite rows the redesign uses (public/parrot/parrot-2x: 336 x 304 cells in a strip). */
const ROWS = { idle: 4, sleep: 4, happy: 8, droopy_idle: 6 } as const;
export type LWhiteRow = keyof typeof ROWS;

const reducedMotion = () =>
  typeof window !== "undefined" && window.matchMedia?.("(prefers-reduced-motion: reduce)").matches === true;

/**
 * L.White, drawn from the same sprites as the desktop companion. Under
 * reduced motion the first frame stays still. Decorative: the screen's words
 * say what matters, so it is hidden from screen readers.
 */
export function LWhite({
  row,
  width,
  className = "",
  style,
}: {
  row: LWhiteRow;
  width: number;
  className?: string;
  style?: React.CSSProperties;
}) {
  const frames = ROWS[row];
  const [frame, setFrame] = useState(0);
  useEffect(() => {
    setFrame(0);
    if (reducedMotion()) return;
    const id = window.setInterval(() => setFrame((f) => (f + 1) % frames), 260);
    return () => window.clearInterval(id);
  }, [frames]);
  const height = Math.round((width * 304) / 336);
  return (
    <div
      aria-hidden="true"
      className={className}
      style={{
        ...style,
        width,
        height,
        backgroundImage: `url(/parrot/parrot-2x/${row}.png)`,
        backgroundSize: `${width * frames}px ${height}px`,
        backgroundPosition: `-${frame * width}px 0`,
        backgroundRepeat: "no-repeat",
      }}
    />
  );
}

/** The branch L.White sits on (and the empty branch while the desktop companion is out). */
export function Branch({ width, className = "" }: { width: number; className?: string }) {
  return <img src="/parrot/props/branch-2x.png" alt="" aria-hidden="true" width={width} className={className} />;
}
