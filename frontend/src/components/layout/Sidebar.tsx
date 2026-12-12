import { useEffect, useRef } from "react";
import { NavLink, useNavigate } from "react-router-dom";
import {
  Activity,
  FileText,
  FolderKanban,
  LayoutDashboard,
  LogOut,
  PanelLeftClose,
  PanelLeftOpen,
  Settings,
  Upload,
  X,
} from "lucide-react";
import { clearStoredUser, getStoredUser } from "../../utils/auth";
import { useAnalysisSession } from "../../hooks/useAnalysisSession";
import { cn } from "../../utils/cn";

interface SidebarProps {
  collapsed: boolean;
  onToggleCollapse: () => void;
  mobileOpen: boolean;
  onCloseMobile: () => void;
}

const NAV_ITEMS = [
  { to: "/dashboard", label: "Overview", icon: LayoutDashboard },
  { to: "/upload", label: "Upload EEG", icon: Upload },
  { to: "/analysis", label: "Sleep Analysis", icon: Activity },
  { to: "/recordings", label: "Recordings", icon: FolderKanban },
  { to: "/reports", label: "AI Reports", icon: FileText },
  { to: "/settings", label: "Settings", icon: Settings },
];

export const Sidebar = ({
  collapsed,
  onToggleCollapse,
  mobileOpen,
  onCloseMobile,
}: SidebarProps) => {
  const navigate = useNavigate();
  const user = getStoredUser();
  const { setSession } = useAnalysisSession();
  const drawerRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!mobileOpen) return undefined;

    const previous =
      document.activeElement instanceof HTMLElement
        ? document.activeElement
        : null;
    const container = drawerRef.current;

    const getFocusable = () =>
      Array.from(
        container?.querySelectorAll<HTMLElement>(
          'a[href], button:not([disabled]), [tabindex]:not([tabindex="-1"])'
        ) ?? []
      );

    getFocusable()[0]?.focus();

    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") {
        event.preventDefault();
        onCloseMobile();
        return;
      }
      if (event.key !== "Tab") return;

      const focusable = getFocusable();
      if (focusable.length === 0) return;

      const first = focusable[0];
      const last = focusable[focusable.length - 1];

      if (event.shiftKey && document.activeElement === first) {
        event.preventDefault();
        last.focus();
      } else if (!event.shiftKey && document.activeElement === last) {
        event.preventDefault();
        first.focus();
      }
    };

    document.addEventListener("keydown", handleKeyDown);
    return () => {
      document.removeEventListener("keydown", handleKeyDown);
      previous?.focus();
    };
  }, [mobileOpen, onCloseMobile]);

  const handleLogout = () => {
    clearStoredUser();
    setSession(null);
    onCloseMobile();
    navigate("/login");
  };

  const renderContent = (isMobile: boolean) => (
    <div className="flex h-full flex-col justify-between bg-surface border-r border-line">
      <div>
        {/* Brand Header */}
        <div className="flex h-16 items-center justify-between gap-2 px-4 border-b border-line">
          <NavLink
            to="/dashboard"
            onClick={onCloseMobile}
            className="flex items-center gap-2.5 min-w-0 rounded-md focus-visible:ring-2 focus-visible:ring-focus"
          >
            <img
              src="/logo.svg"
              alt=""
              aria-hidden="true"
              className="h-8 w-8 shrink-0 rounded-md"
            />
            {(!collapsed || isMobile) && (
              <div className="min-w-0">
                <p className="text-sm font-semibold tracking-tight text-ink truncate">
                  SleepSense AI
                </p>
                <p className="text-[11px] text-ink-muted truncate">
                  Clinical EEG Suite
                </p>
              </div>
            )}
          </NavLink>

          {isMobile ? (
            <button
              type="button"
              onClick={onCloseMobile}
              aria-label="Close navigation"
              className="rounded-md p-1.5 text-ink-muted hover:bg-subtle hover:text-ink cursor-pointer"
            >
              <X className="h-4 w-4" />
            </button>
          ) : (
            <button
              type="button"
              onClick={onToggleCollapse}
              aria-label={collapsed ? "Expand sidebar" : "Collapse sidebar"}
              className="hidden lg:inline-flex rounded-md p-1.5 text-ink-muted hover:bg-subtle hover:text-ink cursor-pointer"
            >
              {collapsed ? (
                <PanelLeftOpen className="h-4 w-4" />
              ) : (
                <PanelLeftClose className="h-4 w-4" />
              )}
            </button>
          )}
        </div>

        {/* Navigation Links */}
        <nav className="p-3 space-y-1" aria-label="Sidebar Navigation">
          {NAV_ITEMS.map(({ to, label, icon: Icon }) => (
            <NavLink
              key={to}
              to={to}
              onClick={onCloseMobile}
              title={collapsed && !isMobile ? label : undefined}
              className={({ isActive }) =>
                cn(
                  "flex items-center gap-3 rounded-md px-3 py-2 text-sm font-medium transition-colors",
                  isActive
                    ? "bg-accent-soft text-accent border border-accent/25"
                    : "text-ink-secondary hover:bg-subtle hover:text-ink border border-transparent",
                  collapsed && !isMobile && "justify-center px-2"
                )
              }
            >
              <Icon className="h-4 w-4 shrink-0" aria-hidden="true" />
              {(!collapsed || isMobile) && <span className="truncate">{label}</span>}
            </NavLink>
          ))}
        </nav>
      </div>

      {/* User Profile & Logout */}
      <div className="border-t border-line p-3 space-y-2">
        {(!collapsed || isMobile) && user && (
          <div className="flex items-center gap-2.5 rounded-md bg-subtle px-3 py-2">
            <span className="flex h-7 w-7 shrink-0 items-center justify-center rounded-full bg-accent text-xs font-semibold text-accent-contrast uppercase">
              {user.name?.slice(0, 2) || "US"}
            </span>
            <div className="min-w-0">
              <p className="text-xs font-medium text-ink truncate">
                {user.name}
              </p>
              <p className="text-[11px] text-ink-muted truncate">
                {user.email}
              </p>
            </div>
          </div>
        )}
        <button
          type="button"
          onClick={handleLogout}
          title={collapsed && !isMobile ? "Logout" : undefined}
          className={cn(
            "w-full flex items-center gap-2.5 rounded-md px-3 py-2 text-sm font-medium text-ink-secondary hover:bg-danger-soft hover:text-danger transition-colors cursor-pointer",
            collapsed && !isMobile && "justify-center px-2"
          )}
        >
          <LogOut className="h-4 w-4 shrink-0" aria-hidden="true" />
          {(!collapsed || isMobile) && <span>Sign Out</span>}
        </button>
      </div>
    </div>
  );

  return (
    <>
      {/* Desktop Sidebar */}
      <aside
        className={cn(
          "hidden lg:block shrink-0 transition-all duration-200 no-print",
          collapsed ? "w-[68px]" : "w-64"
        )}
      >
        <div className="sticky top-0 h-screen">{renderContent(false)}</div>
      </aside>

      {/* Mobile Slide-Over Drawer */}
      {mobileOpen && (
        <div
          className="fixed inset-0 z-50 flex lg:hidden no-print"
          role="dialog"
          aria-modal="true"
          aria-label="Mobile Navigation"
        >
          <div
            onClick={onCloseMobile}
            className="fixed inset-0 bg-overlay backdrop-blur-xs"
            aria-hidden="true"
          />
          <div
            ref={drawerRef}
            id="mobile-navigation"
            className="relative z-10 w-68 max-w-[85vw] h-full"
          >
            {renderContent(true)}
          </div>
        </div>
      )}
    </>
  );
};
