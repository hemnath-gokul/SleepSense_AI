import type { ReactNode } from "react";
import { Navigate } from "react-router-dom";
import { getStoredUser } from "../../utils/auth";

export const ProtectedRoute = ({ children }: { children: ReactNode }) => {
  const user = getStoredUser();
  if (!user?._id) {
    return <Navigate to="/login" replace />;
  }
  return <>{children}</>;
};
