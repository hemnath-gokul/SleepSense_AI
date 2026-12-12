import { useCallback, useEffect, useState } from "react";
import { BACKEND_URL } from "../api/client";

export type ServerHealthStatus = "checking" | "online" | "waking";

interface UseServerHealthResult {
  status: ServerHealthStatus;
  retry: () => void;
}

/**
 * Pings the backend so the UI can explain a cold start instead of failing
 * with an opaque network error. Any failure is treated as "waking" because
 * free-tier hosts commonly drop the first request while booting.
 */
export const useServerHealth = (enabled = true): UseServerHealthResult => {
  const [status, setStatus] = useState<ServerHealthStatus>("checking");
  const [attempt, setAttempt] = useState(0);

  const retry = useCallback(() => {
    setStatus("checking");
    setAttempt((value) => value + 1);
  }, []);

  useEffect(() => {
    if (!enabled) return undefined;

    const controller = new AbortController();
    let cancelled = false;

    setStatus("checking");

    fetch(`${BACKEND_URL}/health`, {
      method: "GET",
      cache: "no-store",
      signal: controller.signal,
    })
      .then((response) => {
        if (cancelled) return;
        setStatus(response.ok ? "online" : "waking");
      })
      .catch((error: unknown) => {
        if (cancelled) return;
        if (error instanceof DOMException && error.name === "AbortError") return;
        setStatus("waking");
      });

    return () => {
      cancelled = true;
      controller.abort();
    };
  }, [enabled, attempt]);

  return { status, retry };
};
