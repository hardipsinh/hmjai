export class HttpError extends Error {
  constructor(message: string, public readonly status: number) { super(message); }
}
export async function apiFetch(path: string, options?: RequestInit): Promise<Response> {
  const headers = new Headers(options?.headers);
  if (!["GET", "HEAD", "OPTIONS"].includes((options?.method || "GET").toUpperCase())) {
    const csrf = await fetch("/api/v1/auth/csrf", { credentials: "same-origin", signal: options?.signal });
    if (!csrf.ok) throw new HttpError("Could not secure this request. Please retry.", csrf.status);
    const { token, headerName } = await csrf.json();
    headers.set(headerName, token);
  }
  const response = await fetch(path.startsWith("/actuator") ? path : `/api/v1${path}`, { ...options, headers, credentials: "same-origin" });
  if (!response.ok) {
    let message = `Request failed (${response.status}).`;
    try {
      const error = await response.json();
      message =
        error.message ||
        (typeof error.error === "string"
          ? error.error
          : error.error?.message) ||
        message;
    } catch {
      /* Keep HTTP context for non-JSON errors. */
    }
    if (response.status === 401 && !path.startsWith("/auth/")) window.dispatchEvent(new Event("session-expired"));
    throw new HttpError(message, response.status);
  }
  return response;
}
export async function api<T>(path: string, options?: RequestInit): Promise<T> {
  const response = await apiFetch(path, options);
  return response.status === 204 ? (undefined as T) : response.json();
}
export function friendlyError(error: unknown) {
  return error instanceof Error
    ? error.message
    : "Something went wrong. Please try again.";
}
export function dateLabel(value?: string) {
  if (!value) return "Date unavailable";
  const date = new Date(value);
  return Number.isNaN(date.getTime())
    ? "Date unavailable"
    : date.toLocaleString(undefined, {
        dateStyle: "medium",
        timeStyle: "short",
      });
}
export function safeUrl(value: string) {
  try {
    const url = new URL(value);
    return ["http:", "https:"].includes(url.protocol) ? url.href : undefined;
  } catch {
    return undefined;
  }
}
