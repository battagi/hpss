export type Role = "ADMIN" | "SUPER_ADMIN";
export type AccountStatus = "INVITED" | "ACTIVE" | "DISABLED";
export interface User {
  id: string;
  email: string;
  fullName: string;
  role: Role;
  status: AccountStatus;
  emailVerified: boolean;
  createdAt: string;
}
export interface AuthResponse {
  accessToken: string;
  expiresIn: number;
  user: User;
}
export interface Message {
  message: string;
}
export interface Page<T> {
  items: T[];
  total: number;
  page: number;
  size: number;
}
export interface Foundation {
  database: string;
  accounts: number;
  pendingAccounts: number;
  apis: number;
  roles: number;
  auditEvents: number;
  schemaVersion: string;
  eventContractVersion: string;
  deliveryStage: string;
}
export function apiMessage(error: unknown): string {
  const err = error as {
    status?: number;
    error?: { message?: string; details?: string[] };
  };
  if (err.status === 0)
    return "Cannot reach the backend. Please check the connection and try again.";
  return (
    err.error?.details?.join(" ") ||
    err.error?.message ||
    "The operation could not be completed. Please try again."
  );
}
