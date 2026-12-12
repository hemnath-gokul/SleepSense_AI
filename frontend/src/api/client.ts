import axios, { type InternalAxiosRequestConfig } from "axios";
import { clearStoredToken, getStoredToken } from "../utils/auth";

export const BACKEND_URL =
  import.meta.env.VITE_BACKEND_URL || "http://localhost:2000";

export const ML_API_URL =
  import.meta.env.VITE_ML_API_URL || "http://localhost:8000";

export const backendClient = axios.create({
  baseURL: BACKEND_URL,
  timeout: 60000,
});

export const mlClient = axios.create({
  baseURL: ML_API_URL,
  timeout: 120000,
});

const attachBearerToken = (
  config: InternalAxiosRequestConfig
): InternalAxiosRequestConfig => {
  const token = getStoredToken();
  if (token) {
    config.headers.Authorization = `Bearer ${token}`;
  }
  return config;
};

backendClient.interceptors.request.use(attachBearerToken);
mlClient.interceptors.request.use(attachBearerToken);

const clearExpiredToken = (error: unknown) => {
  if (axios.isAxiosError(error) && error.response?.status === 401) {
    clearStoredToken();
    window.dispatchEvent(new Event("sleepsense:unauthorized"));
  }
  return Promise.reject(error);
};

backendClient.interceptors.response.use((response) => response, clearExpiredToken);
mlClient.interceptors.response.use((response) => response, clearExpiredToken);

export const extractApiErrorMessage = (
  error: unknown,
  fallback = "An unexpected error occurred."
): string => {
  if (axios.isAxiosError(error)) {
    const data = error.response?.data as
      | { detail?: string; message?: string; error?: string }
      | undefined;
    return data?.detail || data?.message || data?.error || error.message || fallback;
  }
  if (error instanceof Error) {
    return error.message || fallback;
  }
  return fallback;
};

/**
 * True when the request never reached the server (DNS failure, cold start,
 * connection reset, timeout with no response). Distinguishing this from a
 * server-side error lets the UI explain a free-tier wake-up instead of
 * showing a generic failure.
 */
export const isNetworkError = (error: unknown): boolean =>
  axios.isAxiosError(error) && !error.response;
