import type { ReactNode } from "react";
import { Link } from "react-router-dom";
import { Moon, ShieldCheck, Sun, Waves } from "lucide-react";
import { useTheme } from "../../hooks/useTheme";
import { SLEEP_STAGES } from "../../utils/sleepStages";
import { Button } from "../ui/Button";
import { SceneShell } from "../three/SceneShell";

interface AuthLayoutProps {
  title: string;
  subtitle: string;
  children: ReactNode;
}

export const AuthLayout = ({ title, subtitle, children }: AuthLayoutProps) => {
  const { theme, toggleTheme } = useTheme();

  const themeButton = (
    <Button
      variant="ghost"
      size="icon"
      onClick={toggleTheme}
      aria-label={
        theme === "dark" ? "Switch to light mode" : "Switch to dark mode"
      }
    >
      {theme === "dark" ? (
        <Sun className="h-4 w-4" aria-hidden="true" />
      ) : (
        <Moon className="h-4 w-4" aria-hidden="true" />
      )}
    </Button>
  );

  return (
    <div className="min-h-screen bg-canvas text-ink">
      <div className="grid min-h-screen lg:grid-cols-[1.1fr_0.9fr]">
        {/* Left: product context + 3D scene */}
        <section className="relative hidden overflow-hidden border-r border-line bg-surface lg:flex lg:flex-col">
          <div
            aria-hidden="true"
            className="pointer-events-none absolute inset-0 bg-[radial-gradient(ellipse_at_20%_0%,var(--accent-soft),transparent_55%)]"
          />
          <div
            aria-hidden="true"
            className="pointer-events-none absolute inset-0 grid-noise opacity-30"
          />

          <header className="relative z-10 flex items-center justify-between gap-4 px-10 py-7">
            <Link
              to="/"
              className="flex items-center gap-3 rounded-md focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-focus/60"
            >
              <img
                src="/logo.svg"
                alt=""
                aria-hidden="true"
                className="h-9 w-9 rounded-md"
              />
              <span className="leading-tight">
                <span className="block text-sm font-semibold tracking-tight">
                  SleepSense AI
                </span>
                <span className="block text-[11px] text-ink-muted">
                  Polysomnography analytics
                </span>
              </span>
            </Link>
            {themeButton}
          </header>

          <div className="relative z-10 flex flex-1 flex-col justify-center px-10 pb-6">
            <div className="mx-auto w-full max-w-xl">
              <div className="relative h-[300px] w-full overflow-hidden rounded-xl border border-line bg-[radial-gradient(circle_at_50%_40%,var(--accent-soft),transparent_68%)]">
                <SceneShell variant="auth" />
              </div>

              <div className="mt-7 inline-flex items-center gap-2 rounded-full border border-accent/30 bg-accent-soft px-3 py-1 text-xs font-medium text-accent">
                <ShieldCheck className="h-3.5 w-3.5" aria-hidden="true" />
                CNN-LSTM 5-stage EEG classification
              </div>

              <h1 className="mt-4 text-balance text-3xl font-semibold leading-tight tracking-tight text-ink">
                Clinical-grade EEG sleep staging &amp; structured reporting.
              </h1>
              <p className="mt-3 max-w-lg text-pretty text-sm leading-relaxed text-ink-secondary">
                Ingest EEG recordings, review 30-second epoch waveforms and
                hypnograms, and export a structured sleep report from one
                workspace.
              </p>

              <div className="mt-5 flex flex-wrap gap-2">
                {SLEEP_STAGES.map((stage) => (
                  <span
                    key={stage.id}
                    className="inline-flex items-center gap-1.5 rounded-md border border-line bg-canvas px-2 py-1 text-[11px] font-medium text-ink-secondary"
                  >
                    <span
                      aria-hidden="true"
                      className="h-1.5 w-1.5 rounded-full"
                      style={{ backgroundColor: stage.color }}
                    />
                    {stage.shortLabel}
                  </span>
                ))}
              </div>
            </div>
          </div>

          <footer className="relative z-10 flex items-center gap-2 px-10 py-7 text-[11px] text-ink-muted">
            <Waves className="h-3.5 w-3.5 text-accent" aria-hidden="true" />
            Research &amp; healthcare analytics workspace
          </footer>
        </section>

        {/* Right: form */}
        <main className="flex flex-col">
          <div className="flex items-center justify-between px-4 py-5 sm:px-8 lg:hidden">
            <Link
              to="/"
              className="flex items-center gap-3 rounded-md focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-focus/60"
            >
              <img
                src="/logo.svg"
                alt=""
                aria-hidden="true"
                className="h-8 w-8 rounded-md"
              />
              <span className="text-sm font-semibold tracking-tight">
                SleepSense AI
              </span>
            </Link>
            {themeButton}
          </div>

          <div className="flex flex-1 items-center justify-center px-4 pb-10 sm:px-8">
            <div className="w-full max-w-md">
              <div className="rounded-xl border border-line bg-surface p-6 shadow-md sm:p-8">
                <div className="mb-6">
                  <h2 className="text-xl font-semibold tracking-tight text-ink">
                    {title}
                  </h2>
                  <p className="mt-1 text-xs leading-relaxed text-ink-muted">
                    {subtitle}
                  </p>
                </div>
                {children}
              </div>

              <p className="mt-6 text-center text-[11px] leading-relaxed text-ink-muted">
                Protected clinical workspace. Do not upload data you are not
                authorised to process.
              </p>
            </div>
          </div>
        </main>
      </div>
    </div>
  );
};
