import { backendClient } from "./client";
import type { AuthResponse, GetUserResponse, TokenResponse } from "../types";

export interface LoginPayload {
  email: string;
  password: string;
}

export interface RegisterPayload {
  name: string;
  email: string;
  password: string;
}

export const loginUser = async (payload: LoginPayload): Promise<AuthResponse> => {
  const { data } = await backendClient.post<AuthResponse>("/user/login", payload);
  return data;
};

export const registerUser = async (
  payload: RegisterPayload
): Promise<AuthResponse> => {
  const { data } = await backendClient.post<AuthResponse>("/user/register", payload);
  return data;
};

export const getUserProfile = async (userID: string): Promise<GetUserResponse> => {
  const { data } = await backendClient.post<GetUserResponse>("/user/getUser", {
    userID,
  });
  return data;
};

/**
 * Best-effort exchange of the legacy session for a v1 bearer token. The legacy
 * Node backend does not expose this route, so a missing token is not fatal for
 * development; the Java backend and production deployments return one.
 */
export const requestAuthToken = async (
  payload: LoginPayload
): Promise<string | null> => {
  try {
    const { data } = await backendClient.post<TokenResponse>(
      "/api/v1/auth/token",
      payload
    );
    return data.token || null;
  } catch {
    return null;
  }
};
