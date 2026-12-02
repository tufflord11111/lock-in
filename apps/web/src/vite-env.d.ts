/// <reference types="vite/client" />

interface ImportMetaEnv {
  readonly VITE_PARROT_DEBUG?: string;
  readonly VITE_PARROT_TOUR?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}
