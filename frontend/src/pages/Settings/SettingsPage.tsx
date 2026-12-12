import { useNavigate } from "react-router-dom";
import { LogOut, Moon, Sliders, Sun, User } from "lucide-react";
import { BACKEND_URL, ML_API_URL } from "../../api/client";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import {
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
} from "../../components/ui/Card";
import { useAnalysisSession } from "../../hooks/useAnalysisSession";
import { usePreferences } from "../../hooks/usePreferences";
import { useTheme } from "../../hooks/useTheme";
import { useToast } from "../../hooks/useToast";
import { useUserRecordings } from "../../hooks/useUserRecordings";
import { clearStoredUser } from "../../utils/auth";
import { cn } from "../../utils/cn";

const SettingsPage = () => {
  const navigate = useNavigate();
  const { theme, setTheme } = useTheme();
  const { preferences, updatePreferences } = usePreferences();
  const { profile, recordings } = useUserRecordings();
  const { setSession } = useAnalysisSession();
  const { toast } = useToast();

  const handleLogout = () => {
    clearStoredUser();
    setSession(null);
    toast({ variant: "info", title: "Signed out" });
    navigate("/login");
  };

  return (
    <div className="space-y-6 max-w-4xl">
      {/* User Profile & Account Information */}
      <Card>
        <CardHeader>
          <div className="flex items-center gap-2.5">
            <User className="h-4 w-4 text-accent" />
            <div>
              <CardTitle>Account Profile</CardTitle>
              <CardDescription>
                Active SleepSense AI workspace identity
              </CardDescription>
            </div>
          </div>
          <Badge variant="success">Authenticated</Badge>
        </CardHeader>
        <CardContent className="grid grid-cols-1 sm:grid-cols-2 gap-4 text-xs">
          <div className="rounded-md border border-line bg-canvas p-3.5">
            <p className="text-ink-muted">Full Name</p>
            <p className="mt-1 text-sm font-medium text-ink">
              {profile?.name || "—"}
            </p>
          </div>
          <div className="rounded-md border border-line bg-canvas p-3.5">
            <p className="text-ink-muted">Email Address</p>
            <p className="mt-1 text-sm font-medium text-ink">
              {profile?.email || "—"}
            </p>
          </div>
          <div className="rounded-md border border-line bg-canvas p-3.5">
            <p className="text-ink-muted">Account ID</p>
            <p className="mt-1 font-mono text-xs text-ink-secondary break-all">
              {profile?._id || "—"}
            </p>
          </div>
          <div className="rounded-md border border-line bg-canvas p-3.5">
            <p className="text-ink-muted">Saved Recordings</p>
            <p className="mt-1 text-sm font-medium tabular-nums text-ink">
              {recordings.length}
            </p>
          </div>
        </CardContent>
      </Card>

      {/* Theme Preferences */}
      <Card>
        <CardHeader>
          <div>
            <CardTitle>Appearance Theme</CardTitle>
            <CardDescription>
              Switch between Dark Navy and Clinical Light interfaces
            </CardDescription>
          </div>
        </CardHeader>
        <CardContent className="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <button
            type="button"
            onClick={() => setTheme("dark")}
            aria-pressed={theme === "dark"}
            className={cn(
              "rounded-lg border p-4 text-left transition-colors cursor-pointer",
              theme === "dark"
                ? "border-accent bg-accent-soft"
                : "border-line bg-canvas hover:border-line-strong"
            )}
          >
            <div className="flex items-center justify-between">
              <span className="inline-flex items-center gap-2 text-sm font-semibold text-ink">
                <Moon className="h-4 w-4 text-accent" />
                Dark Navy
              </span>
              {theme === "dark" && <Badge variant="info">Active</Badge>}
            </div>
            <p className="mt-1.5 text-xs text-ink-muted">
              Low-glare clinical navy surface designed for extended EEG review.
            </p>
          </button>

          <button
            type="button"
            onClick={() => setTheme("light")}
            aria-pressed={theme === "light"}
            className={cn(
              "rounded-lg border p-4 text-left transition-colors cursor-pointer",
              theme === "light"
                ? "border-accent bg-accent-soft"
                : "border-line bg-canvas hover:border-line-strong"
            )}
          >
            <div className="flex items-center justify-between">
              <span className="inline-flex items-center gap-2 text-sm font-semibold text-ink">
                <Sun className="h-4 w-4 text-warning" />
                Clinical Light
              </span>
              {theme === "light" && <Badge variant="info">Active</Badge>}
            </div>
            <p className="mt-1.5 text-xs text-ink-muted">
              High-contrast daytime workspace for reports and printed reviews.
            </p>
          </button>
        </CardContent>
      </Card>

      {/* Application Preferences */}
      <Card>
        <CardHeader>
          <div className="flex items-center gap-2.5">
            <Sliders className="h-4 w-4 text-accent" />
            <div>
              <CardTitle>Analysis &amp; Workspace Preferences</CardTitle>
              <CardDescription>
                Customize EEG playback and recordings table behavior
              </CardDescription>
            </div>
          </div>
        </CardHeader>
        <CardContent className="space-y-4 text-xs">
          <label className="flex items-center justify-between gap-4 rounded-md border border-line bg-canvas p-3.5 cursor-pointer">
            <div>
              <p className="text-sm font-medium text-ink">
                Auto-play EEG waveform on analysis open
              </p>
              <p className="text-ink-muted">
                Automatically advance one 30-second epoch every 3 seconds
              </p>
            </div>
            <input
              type="checkbox"
              checked={preferences.autoPlayWaveform}
              onChange={(e) =>
                updatePreferences({ autoPlayWaveform: e.target.checked })
              }
              className="h-4 w-4 accent-accent cursor-pointer"
            />
          </label>

          <label className="flex items-center justify-between gap-4 rounded-md border border-line bg-canvas p-3.5 cursor-pointer">
            <div>
              <p className="text-sm font-medium text-ink">
                Compact recordings table density
              </p>
              <p className="text-ink-muted">
                Use tighter row padding in the Recordings table
              </p>
            </div>
            <input
              type="checkbox"
              checked={preferences.compactTables}
              onChange={(e) =>
                updatePreferences({ compactTables: e.target.checked })
              }
              className="h-4 w-4 accent-accent cursor-pointer"
            />
          </label>

          <div className="flex flex-wrap items-center justify-between gap-4 rounded-md border border-line bg-canvas p-3.5">
            <div>
              <p className="text-sm font-medium text-ink">
                Hypnogram epochs per window
              </p>
              <p className="text-ink-muted">
                Number of 30-second bars rendered per hypnogram page
              </p>
            </div>
            <select
              aria-label="Hypnogram epochs per window"
              value={preferences.epochsPerWindow}
              onChange={(e) =>
                updatePreferences({ epochsPerWindow: Number(e.target.value) })
              }
              className="h-9 rounded-md border border-line-strong bg-surface px-3 text-xs text-ink"
            >
              <option value={10}>10 epochs (30s)</option>
              <option value={20}>20 epochs (60s)</option>
              <option value={40}>40 epochs (2 min)</option>
            </select>
          </div>
        </CardContent>
      </Card>

      {/* Endpoints & Session Logout */}
      <Card>
        <CardHeader>
          <div>
            <CardTitle>Connected Endpoints &amp; Session</CardTitle>
            <CardDescription>
              Configured API targets baked into this frontend build
            </CardDescription>
          </div>
        </CardHeader>
        <CardContent className="space-y-4">
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3 text-xs">
            <div className="rounded-md border border-line bg-canvas p-3">
              <p className="text-ink-muted">Backend API</p>
              <p className="mt-1 font-mono text-ink-secondary break-all">
                {BACKEND_URL}
              </p>
            </div>
            <div className="rounded-md border border-line bg-canvas p-3">
              <p className="text-ink-muted">ML Inference API</p>
              <p className="mt-1 font-mono text-ink-secondary break-all">
                {ML_API_URL}
              </p>
            </div>
          </div>

          <div className="pt-2 flex justify-end">
            <Button variant="danger" onClick={handleLogout}>
              <LogOut className="h-4 w-4" />
              Sign Out of Workspace
            </Button>
          </div>
        </CardContent>
      </Card>
    </div>
  );
};

export default SettingsPage;
