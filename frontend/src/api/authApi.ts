import { request } from "./stockApi";
import type { StoreRole } from "../layouts/navigation";

export interface AuthStore {
  id: number;
  name: string;
  currency: string;
  role: StoreRole;
}

export interface AuthSession {
  userId: number;
  fullName: string;
  email: string;
  stores: AuthStore[];
}

export interface LoginInput {
  email: string;
  password: string;
}

export interface RegisterInput extends LoginInput {
  fullName: string;
  storeName: string;
  currency: string;
  timezone: string;
}

export async function initializeSession(): Promise<AuthSession | null> {
  await request<{ headerName: string; token: string }>("/api/auth/csrf");
  try {
    return await request<AuthSession>("/api/auth/me");
  } catch (error) {
    if (error instanceof Error && "status" in error && error.status === 401) return null;
    throw error;
  }
}

export async function signIn(input: LoginInput): Promise<AuthSession> {
  return request<AuthSession>("/api/auth/login", { method: "POST", body: input });
}

export async function register(input: RegisterInput): Promise<AuthSession> {
  return request<AuthSession>("/api/auth/register", { method: "POST", body: input });
}

export async function signOut(): Promise<void> {
  await request<void>("/api/auth/logout", { method: "POST" });
}
