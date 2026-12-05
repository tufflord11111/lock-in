/**
 * Stable per-install identity, persisted in localStorage.
 *
 * Shared by useOmniSync (device heartbeat / minutes) and useFocusSession
 * (sessionState origin tagging) so both agree on which writes are "ours".
 * Logic is unchanged from the original inline useMemo in useOmniSync — it
 * was extracted so the two hooks can never drift onto different ids.
 */
const DEVICE_ID_KEY = "lockin_device_id";

export function getDeviceId(): string {
  let id = localStorage.getItem(DEVICE_ID_KEY);
  if (!id) {
    id = crypto.randomUUID();
    localStorage.setItem(DEVICE_ID_KEY, id);
  }
  return id;
}

/**
 * What kind of device wrote a sessionState, from its originDeviceId's prefix,
 * for the desktop's log. Only the kind ever leaves the webview, never the id.
 * The Android app stamps "android-"; desktop, web and the web-based phone
 * build stamp a bare UUID today, so those read "unknown" until they carry
 * "desktop-" or "web-".
 */
export type DeviceKind = "desktop" | "phone" | "web" | "unknown";

export function deviceKind(originDeviceId: unknown): DeviceKind {
  if (typeof originDeviceId !== "string") return "unknown";
  if (originDeviceId.startsWith("android-")) return "phone";
  if (originDeviceId.startsWith("desktop-")) return "desktop";
  if (originDeviceId.startsWith("web-")) return "web";
  return "unknown";
}
