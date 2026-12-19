import { useEffect, useState, type ReactNode } from "react";
import { useNavigate } from "react-router-dom";
import { useAnalysisSession } from "../../hooks/useAnalysisSession";
import { useToast } from "../../hooks/useToast";
import { clearStoredUser } from "../../utils/auth";
import { Sidebar } from "./Sidebar";
import { TopBar } from "./TopBar";

export const AppShell = ({ children }: { children: ReactNode }) => {
  const [collapsed, setCollapsed] = useState(false);
  const [mobileOpen, setMobileOpen] = useState(false);
  const navigate = useNavigate();
  const { setSession } = useAnalysisSession();
  const { toast } = useToast();

  // The API client raises this when a bearer token is missing or has expired.
  useEffect(() => {
    const handleUnauthorized = () => {
      clearStoredUser();
      setSession(null);
      toast({
        variant: "info",
        title: "Session expired",
        description: "Please sign in again to continue.",
      });
      navigate("/login", { replace: true });
    };
    window.addEventListener("sleepsense:unauthorized", handleUnauthorized);
    return () =>
      window.removeEventListener("sleepsense:unauthorized", handleUnauthorized);
  }, [navigate, setSession, toast]);

  return (
    <div className="min-h-screen flex bg-canvas text-ink">
      <a href="#main" className="skip-link">
        Skip to main content
      </a>
      <Sidebar
        collapsed={collapsed}
        onToggleCollapse={() => setCollapsed((prev) => !prev)}
        mobileOpen={mobileOpen}
        onCloseMobile={() => setMobileOpen(false)}
      />
      <div className="flex-1 min-w-0 flex flex-col">
        <TopBar
          mobileNavOpen={mobileOpen}
          onOpenMobileNav={() => setMobileOpen(true)}
        />
        <main
          id="main"
          tabIndex={-1}
          className="flex-1 px-4 py-6 sm:px-6 lg:px-8 max-w-7xl w-full mx-auto focus:outline-none"
        >
          {children}
        </main>
      </div>
    </div>
  );
};
