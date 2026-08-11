/// <reference types="vite/client" />

interface ImportMetaEnv {
  /**
   * Base URL for the API. Defaults to the relative path `/api/v1`, which works both behind the
   * dev proxy and in production when the frontend is served from the same origin as the API.
   * Only set this when the API lives on a different origin - and remember that the backend's
   * CORS allow-list must then include the frontend origin.
   */
  readonly VITE_API_BASE_URL?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}
