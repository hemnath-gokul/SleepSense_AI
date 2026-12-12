import { Link, useLocation } from "react-router-dom";
import { Activity, Menu, Moon, Sun, Upload } from "lucide-react";
import { useTheme } from "../../hooks/useTheme";
import { useAnalysisSession } from "../../hooks/useAnalysisSession";
import { Badge } from "../ui/Badge";
import { Button } from "../ui/Button";

interface TopBarProps {
  onOpenMobileNav: () => void;
  mobileNavOpen?: boolean;
}

const ROUTE_META: Record<string, { title: string; subtitle: string }> = {
  "/dashboard": {
    title: "Overview",
    subtitle: "Clinical EEG summary, sleep quality trends, and recent activity",
  },
  "/upload": {
    title: "Upload EEG",
    subtitle: "Ingest .pt polysomnography trials into CNN-LSTM & Gemini pipeline",
  },
  "/analysis": {
    title: "Sleep Analysis",
    subtitle: "Epoch-by-epoch waveform telemetry, hypnogram, and staging metrics",
  },
  "/recordings": {
    title: "Recordings",
    subtitle: "Manage analyzed EEG recordings, ratings, and raw .pt files",
  },
  "/reports": {
    title: "AI Reports",
    subtitle: "Review, filter, download, and print Gemini-generated sleep reports",
  },
  "/settings": {
    title: "Settings",
    subtitle: "Profile details, appearance theme, and analysis workspace preferences",
  },
};

export const TopBar = ({ onOpenMobileNav, mobileNavOpen }: TopBarProps) => {
  const { pathname } = useLocation();
  const { theme, toggleTheme } = useTheme();
  const { session } = useAnalysisSession();

  const meta = ROUTE_META[pathname] ?? {
    title: "SleepSense AI",
    subtitle: "EEG Sleep Stage Analytics",
  };

  return (
    <header className="sticky top-0 z-30 h-16 border-b border-line bg-surface/95 backdrop-blur-sm px-4 sm:px-6 flex items-center justify-between gap-4 no-print">
      <div className="flex items-center gap-3 min-w-0">
        <button
          type="button"
          onClick={onOpenMobileNav}
          aria-label="Open navigation menu"
          aria-expanded={mobileNavOpen ?? false}
          aria-controls="mobile-navigation"
          className="lg:hidden rounded-md p-2 text-ink-secondary hover:bg-subtle hover:text-ink cursor-pointer"
        >
          <Menu className="h-5 w-5" />
        </button>
        <div className="min-w-0">
          <h1 className="text-base font-semibold tracking-tight text-ink truncate">
            {meta.title}
          </h1>
          <p className="hidden sm:block text-xs text-ink-muted truncate">
            {meta.subtitle}
          </p>
        </div>
      </div>

      <div className="flex items-center gap-2.5 shrink-0">
        {session && (
          <Link to="/analysis" className="hidden md:inline-flex">
            <Badge variant="info" className="py-1 px-2.5 hover:opacity-90">
              <Activity className="h-3 w-3" />
              <span className="max-w-[140px] truncate">{session.fileName}</span>
            </Badge>
          </Link>
        )}

        {pathname !== "/upload" && (
          <Link to="/upload">
            <Button size="sm" variant="outline" className="hidden sm:inline-flex">
              <Upload className="h-3.5 w-3.5" />
              New Analysis
            </Button>
          </Link>
        )}

        <Button
          variant="ghost"
          size="icon"
          onClick={toggleTheme}
          aria-label={
            theme === "dark" ? "Switch to light mode" : "Switch to dark mode"
          }
          title={theme === "dark" ? "Switch to light mode" : "Switch to dark mode"}
        >
          {theme === "dark" ? (
            <Sun className="h-4 w-4 text-accent" />
          ) : (
            <Moon className="h-4 w-4 text-ink-secondary" />
          )}
        </Button>
      </div>
    </header>
  );
};
