import { invoke } from "@tauri-apps/api/core";

export const TERMS_URL = "https://lockinme.com/terms";
export const PRIVACY_URL = "https://lockinme.com/privacy";

const isTauri =
  typeof window !== "undefined" && !!(window as unknown as { __TAURI_INTERNALS__?: unknown }).__TAURI_INTERNALS__;

/**
 * Terms and Privacy, as real links. In the desktop app the webview can't open
 * a browser itself, so the click goes to Rust's open_billing_url, which allows
 * exactly these two pages besides Stripe's (billing.rs).
 */
export function LegalLink({ href, children, className }: { href: string; children: React.ReactNode; className?: string }) {
  return (
    <a
      href={href}
      target="_blank"
      rel="noopener noreferrer"
      className={className ?? "underline underline-offset-2 hover:text-ink"}
      onClick={(e) => {
        if (!isTauri) return;
        e.preventDefault();
        invoke("open_billing_url", { url: href }).catch((err) => console.warn("[Legal] couldn't open", href, err));
      }}
    >
      {children}
    </a>
  );
}

/** "Terms · Privacy", for a footer line. */
export function LegalLinks({ className }: { className?: string }) {
  return (
    <span className={className}>
      <LegalLink href={TERMS_URL}>Terms</LegalLink>
      {" · "}
      <LegalLink href={PRIVACY_URL}>Privacy</LegalLink>
    </span>
  );
}

/** Settings → Legal: the two pages, always shown (not only while the paywall is on). */
export function LegalSettingsRow() {
  return (
    <section
      className="bg-surface border-1 border-ink p-6 rounded-2xl shadow-[shadow:var(--shadow-2)] flex flex-col gap-3"
      aria-labelledby="legal-heading"
    >
      <h2 id="legal-heading" className="text-[10px] font-black label-plain tracking-[0.2em] text-ink/30">
        LEGAL
      </h2>
      <div className="flex gap-6 text-sm font-black text-ink">
        <LegalLink href={TERMS_URL} className="underline underline-offset-4 hover:text-ink/70">
          Terms of Service
        </LegalLink>
        <LegalLink href={PRIVACY_URL} className="underline underline-offset-4 hover:text-ink/70">
          Privacy Policy
        </LegalLink>
      </div>
    </section>
  );
}
