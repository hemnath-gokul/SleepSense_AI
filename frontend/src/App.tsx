import { Suspense, lazy, type ReactNode } from "react";
import { BrowserRouter, Navigate, Route, Routes } from "react-router-dom";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { AppShell } from "./components/layout/AppShell";
import { ErrorBoundary } from "./components/layout/ErrorBoundary";
import { ProtectedRoute } from "./components/layout/ProtectedRoute";
import { Skeleton } from "./components/ui/Skeleton";
import { AnalysisSessionProvider } from "./hooks/useAnalysisSession";
import { PreferencesProvider } from "./hooks/usePreferences";
import { ThemeProvider } from "./hooks/useTheme";
import { ToastProvider } from "./hooks/useToast";
import { getStoredUser } from "./utils/auth";

const LandingPage = lazy(() => import("./pages/Landing/LandingPage"));
const LoginPage = lazy(() => import("./pages/Auth/LoginPage"));
const RegisterPage = lazy(() => import("./pages/Auth/RegisterPage"));
const OverviewPage = lazy(() => import("./pages/Dashboard/OverviewPage"));
const UploadPage = lazy(() => import("./pages/Upload/UploadPage"));
const SleepAnalysisPage = lazy(
  () => import("./pages/Analysis/SleepAnalysisPage")
);
const RecordingsPage = lazy(
  () => import("./pages/Recordings/RecordingsPage")
);
const AIReportsPage = lazy(() => import("./pages/Reports/AIReportsPage"));
const SettingsPage = lazy(() => import("./pages/Settings/SettingsPage"));

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      retry: 1,
      refetchOnWindowFocus: false,
    },
  },
});

const PageFallback = () => (
  <div className="space-y-4 p-2">
    <Skeleton className="h-24 w-full" />
    <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
      <Skeleton className="h-28 w-full" />
      <Skeleton className="h-28 w-full" />
      <Skeleton className="h-28 w-full" />
      <Skeleton className="h-28 w-full" />
    </div>
    <Skeleton className="h-64 w-full" />
  </div>
);

const FullPageFallback = () => (
  <div className="flex min-h-screen items-center justify-center bg-canvas p-6">
    <Skeleton className="h-96 w-full max-w-md" />
  </div>
);

const AuthenticatedShellRoute = ({ children }: { children: ReactNode }) => (
  <ProtectedRoute>
    <AppShell>
      <Suspense fallback={<PageFallback />}>{children}</Suspense>
    </AppShell>
  </ProtectedRoute>
);

const GuestOnlyRoute = ({ children }: { children: ReactNode }) => {
  const user = getStoredUser();
  if (user?._id) {
    return <Navigate to="/dashboard" replace />;
  }
  return <>{children}</>;
};

const App = () => {
  return (
    <ErrorBoundary>
      <QueryClientProvider client={queryClient}>
        <ThemeProvider>
          <PreferencesProvider>
            <ToastProvider>
              <AnalysisSessionProvider>
                <BrowserRouter>
                  <Routes>
                    <Route
                      path="/"
                      element={
                        <Suspense fallback={<FullPageFallback />}>
                          <LandingPage />
                        </Suspense>
                      }
                    />
                    <Route
                      path="/login"
                      element={
                        <GuestOnlyRoute>
                          <Suspense fallback={<FullPageFallback />}>
                            <LoginPage />
                          </Suspense>
                        </GuestOnlyRoute>
                      }
                    />
                    <Route
                      path="/register"
                      element={
                        <GuestOnlyRoute>
                          <Suspense fallback={<FullPageFallback />}>
                            <RegisterPage />
                          </Suspense>
                        </GuestOnlyRoute>
                      }
                    />

                    <Route
                      path="/dashboard"
                      element={
                        <AuthenticatedShellRoute>
                          <OverviewPage />
                        </AuthenticatedShellRoute>
                      }
                    />
                    <Route
                      path="/upload"
                      element={
                        <AuthenticatedShellRoute>
                          <UploadPage />
                        </AuthenticatedShellRoute>
                      }
                    />
                    <Route
                      path="/analysis"
                      element={
                        <AuthenticatedShellRoute>
                          <SleepAnalysisPage />
                        </AuthenticatedShellRoute>
                      }
                    />
                    <Route
                      path="/recordings"
                      element={
                        <AuthenticatedShellRoute>
                          <RecordingsPage />
                        </AuthenticatedShellRoute>
                      }
                    />
                    <Route
                      path="/files"
                      element={<Navigate to="/recordings" replace />}
                    />
                    <Route
                      path="/reports"
                      element={
                        <AuthenticatedShellRoute>
                          <AIReportsPage />
                        </AuthenticatedShellRoute>
                      }
                    />
                    <Route
                      path="/settings"
                      element={
                        <AuthenticatedShellRoute>
                          <SettingsPage />
                        </AuthenticatedShellRoute>
                      }
                    />
                    <Route path="*" element={<Navigate to="/" replace />} />
                  </Routes>
                </BrowserRouter>
              </AnalysisSessionProvider>
            </ToastProvider>
          </PreferencesProvider>
        </ThemeProvider>
      </QueryClientProvider>
    </ErrorBoundary>
  );
};

export default App;
