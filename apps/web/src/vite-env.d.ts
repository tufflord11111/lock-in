/// <reference types="vite/client" />

interface ImportMetaEnv {
  readonly VITE_PARROT_DEBUG?: string;
  readonly VITE_PARROT_TOUR?: string;
  /** "1": the 1.4 redesign (src/redesign/flag.ts). Never set by a release build. */
  readonly VITE_REDESIGN_14?: string;
  /** Sign in with Google: the "Desktop app" OAuth client (docs/GOOGLE_SIGNIN.md). Unset = no Google button. */
  readonly VITE_GOOGLE_DESKTOP_CLIENT_ID?: string;
  /** That client's secret. Google requires it for Desktop clients and says it is not confidential; kept out of the repo. */
  readonly VITE_GOOGLE_DESKTOP_CLIENT_SECRET?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}
