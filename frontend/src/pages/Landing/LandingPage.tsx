import { Link } from "react-router-dom";
import { motion, useReducedMotion } from "framer-motion";
import {
  Activity,
  ArrowRight,
  Brain,
  Check,
  Clock,
  FileText,
  Layers,
  Lock,
  Moon,
  ShieldCheck,
  Sun,
  Waves,
} from "lucide-react";
import { SceneShell } from "../../components/three/SceneShell";
import { Button } from "../../components/ui/Button";
import { useTheme } from "../../hooks/useTheme";
import { getStoredUser } from "../../utils/auth";
import { cn } from "../../utils/cn";

const CAPABILITIES = [
  {
    icon: Brain,
    title: "Five-stage EEG staging",
    body: "Wake, N1, N2, N3 and REM classified from 30-second epochs by a CNN-LSTM model, with per-epoch confidence when available.",
  },
  {
    icon: Waves,
    title: "Signal-first ingestion",
    body: "Drop a preprocessed .pt tensor and watch the pipeline advance from upload to inference to a signed report.",
  },
  {
    icon: FileText,
    title: "Structured clinical reports",
    body: "Deterministic sleep metrics and a narrative summary, printable to A4 and exportable as PDF from the viewer.",
  },
  {
    icon: Layers,
    title: "Longitudinal history",
    body: "Every recording, stage distribution and report stays attached to the patient workspace for review and comparison.",
  },
  {
    icon: Clock,
    title: "Cold-start aware",
    body: "A dedicated waking state and retry path replace the generic network error when a free-tier server spins up.",
  },
  {
    icon: ShieldCheck,
    title: "Security by default",
    body: "BCrypt password hashing, stateless JWT sessions, role-aware access and token-only API calls. No credentials in storage responses.",
  },
] as const;

const WORKFLOW = [
  {
    step: "01",
    title: "Ingest",
    body: "Upload a preprocessed EEG tensor. The pipeline validates type, size and shape before anything is sent to the model.",
  },
  {
    step: "02",
    title: "Stage",
    body: "The CNN-LSTM labels each epoch. A hypnogram, stage distribution and confidence view render as results arrive.",
  },
  {
    step: "03",
    title: "Report",
    body: "Sleep metrics are computed deterministically, then narrated. Review, print, or hand off the report.",
  },
] as const;

const SECURITY_POINTS = [
  "BCrypt hashing, never plaintext",
  "Stateless JWT access tokens",
  "CORS scoped to allowed origins",
  "Rate-limited auth endpoints",
] as const;

const LandingPage = () => {
  const { theme, toggleTheme } = useTheme();
  const user = getStoredUser();
  const reduceMotion = useReducedMotion();

  // Only the above-fold hero animates. Everything below stays visible without
  // JavaScript or scroll observers, which keeps print/PDF and full-page capture
  // correct and avoids content hidden at opacity 0.
  const heroReveal = (delay = 0) =>
    reduceMotion
      ? {}
      : {
          initial: { opacity: 0, y: 18 },
          animate: { opacity: 1, y: 0 },
          transition: { duration: 0.55, delay, ease: "easeOut" as const },
        };

  const primaryHref = user?._id ? "/dashboard" : "/register";

  return (
    <div className="min-h-screen overflow-hidden bg-canvas text-ink">
      <a href="#main" className="skip-link">
        Skip to content
      </a>

      <div
        aria-hidden="true"
        className="pointer-events-none absolute inset-x-0 top-0 h-[720px] bg-[radial-gradient(ellipse_at_50%_-10%,var(--accent-soft),transparent_62%)]"
      />

      <header className="relative z-20 mx-auto flex max-w-7xl items-center justify-between gap-4 px-4 py-5 sm:px-6 lg:px-8">
        <Link
          to="/"
          className="flex items-center gap-3 rounded-md focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-focus/60"
        >
          <img src="/logo.svg" alt="" aria-hidden="true" className="h-9 w-9 rounded-md" />
          <span className="leading-tight">
            <span className="block text-sm font-semibold tracking-tight">
              SleepSense AI
            </span>
            <span className="block text-[11px] text-ink-muted">
              Clinical sleep intelligence
            </span>
          </span>
        </Link>

        <nav aria-label="Primary" className="hidden items-center gap-1 md:flex">
          {[
            ["Platform", "#platform"],
            ["Workflow", "#workflow"],
            ["Security", "#security"],
          ].map(([label, href]) => (
            <a
              key={href}
              href={href}
              className="rounded-md px-3 py-2 text-sm font-medium text-ink-secondary transition-colors hover:bg-subtle hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-focus/60"
            >
              {label}
            </a>
          ))}
        </nav>

        <div className="flex items-center gap-2">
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

          {user?._id ? (
            <Link to="/dashboard" className="hidden sm:block">
              <Button>Open workspace</Button>
            </Link>
          ) : (
            <>
              <Link
                to="/login"
                className="rounded-md px-3 py-2 text-sm font-medium text-ink-secondary transition-colors hover:bg-subtle hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-focus/60"
              >
                Sign in
              </Link>
              <Link to="/register" className="hidden sm:block">
                <Button>Get started</Button>
              </Link>
            </>
          )}
        </div>
      </header>

      <main id="main" className="relative z-10">
        <section className="mx-auto grid max-w-7xl items-center gap-10 px-4 pb-16 pt-8 sm:px-6 lg:grid-cols-[1.05fr_0.95fr] lg:gap-14 lg:px-8 lg:pb-24 lg:pt-14">
          <motion.div {...heroReveal()} className="max-w-2xl">
            <span className="inline-flex items-center gap-2 rounded-full border border-accent/30 bg-accent-soft px-3 py-1 text-xs font-medium text-accent">
              <Activity className="h-3.5 w-3.5" aria-hidden="true" />
              EEG sleep staging workspace
            </span>

            <h1 className="mt-5 text-balance text-4xl font-semibold leading-[1.08] tracking-tight sm:text-5xl lg:text-6xl">
              Read the night.
              <span className="block text-accent">Report with confidence.</span>
            </h1>

            <p className="mt-5 max-w-xl text-pretty text-base leading-relaxed text-ink-secondary sm:text-lg">
              SleepSense turns raw EEG epochs into a staged hypnogram, a stage
              distribution and a structured clinical report — in one calm,
              auditable workspace built for sleep labs and research teams.
            </p>

            <div className="mt-8 flex flex-wrap items-center gap-3">
              <Link to={primaryHref}>
                <Button size="lg">
                  {user?._id ? "Open dashboard" : "Start an analysis"}
                  <ArrowRight className="h-4 w-4" aria-hidden="true" />
                </Button>
              </Link>
              <Link to={user?._id ? "/upload" : "/login"}>
                <Button variant="outline" size="lg">
                  {user?._id ? "Upload a recording" : "Sign in to workspace"}
                </Button>
              </Link>
            </div>

            <dl className="mt-10 grid max-w-lg grid-cols-2 gap-x-6 gap-y-4 border-t border-line pt-6 sm:grid-cols-4">
              {[
                ["5", "Sleep stages"],
                ["100 Hz", "EEG sampling"],
                ["30 s", "Epoch window"],
                ["JWT", "Session auth"],
              ].map(([value, label]) => (
                <div key={label}>
                  <dt className="text-[11px] font-medium uppercase tracking-wide text-ink-muted">
                    {label}
                  </dt>
                  <dd className="tabular mt-1 text-lg font-semibold tracking-tight text-ink">
                    {value}
                  </dd>
                </div>
              ))}
            </dl>
          </motion.div>

          <motion.div {...heroReveal(0.12)} className="relative">
            <div className="glass-panel relative overflow-hidden rounded-xl p-2 shadow-lg">
              <div className="relative aspect-[4/3] overflow-hidden rounded-lg border border-line/60 bg-[radial-gradient(circle_at_50%_35%,var(--accent-soft),transparent_65%)]">
                <SceneShell variant="hero" />
                <span className="absolute left-4 top-4 inline-flex items-center gap-1.5 rounded-full border border-line bg-surface/80 px-2.5 py-1 text-[11px] font-medium text-ink-secondary backdrop-blur">
                  <span className="h-1.5 w-1.5 rounded-full bg-success" aria-hidden="true" />
                  Model ready
                </span>
                <span className="absolute bottom-4 right-4 rounded-full border border-line bg-surface/80 px-2.5 py-1 font-mono text-[10px] text-ink-muted backdrop-blur">
                  CNN-LSTM · 5-class
                </span>
              </div>
            </div>

            <div
              aria-hidden="true"
              className="glass-panel absolute -left-4 top-10 hidden w-40 rounded-lg p-3 shadow-md sm:block"
            >
              <p className="text-[10px] font-medium uppercase tracking-wide text-ink-muted">
                Current epoch
              </p>
              <p className="mt-1 flex items-center gap-2 text-sm font-semibold text-ink">
                <span className="h-2 w-2 rounded-full bg-stage-n3" />
                N3 · Deep
              </p>
              <div className="mt-2 h-1 overflow-hidden rounded-full bg-subtle">
                <div className="h-full w-2/3 rounded-full bg-stage-n3" />
              </div>
            </div>

            <div
              aria-hidden="true"
              className="glass-panel absolute -right-3 bottom-14 hidden w-44 rounded-lg p-3 shadow-md sm:block"
            >
              <p className="text-[10px] font-medium uppercase tracking-wide text-ink-muted">
                Pipeline
              </p>
              <p className="mt-1 flex items-center gap-1.5 text-xs font-medium text-ink">
                <Check className="h-3.5 w-3.5 text-success" />
                Report generated
              </p>
              <p className="mt-1 font-mono text-[10px] text-ink-muted">
                stages · metrics · PDF
              </p>
            </div>
          </motion.div>
        </section>

        <section
          id="platform"
          aria-labelledby="platform-heading"
          className="border-y border-line bg-surface/60"
        >
          <div className="mx-auto max-w-7xl px-4 py-16 sm:px-6 lg:px-8 lg:py-20">
            <div className="max-w-2xl">
              <p className="text-xs font-semibold uppercase tracking-[0.18em] text-accent">
                Platform
              </p>
              <h2
                id="platform-heading"
                className="mt-3 text-balance text-3xl font-semibold tracking-tight sm:text-4xl"
              >
                Everything a sleep lab needs after the electrode comes off.
              </h2>
              <p className="mt-3 text-pretty text-sm leading-relaxed text-ink-secondary sm:text-base">
                A focused set of tools for staging, review and reporting — without
                a dashboard full of decoration.
              </p>
            </div>

            <div className="mt-10 grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
              {CAPABILITIES.map((item) => (
                <article
                  key={item.title}
                  className="group rounded-lg border border-line bg-canvas p-5 transition-colors hover:border-accent/40"
                >
                  <span className="flex h-10 w-10 items-center justify-center rounded-md border border-line bg-subtle text-accent transition-colors group-hover:border-accent/30 group-hover:bg-accent-soft">
                    <item.icon className="h-5 w-5" aria-hidden="true" />
                  </span>
                  <h3 className="mt-4 text-sm font-semibold tracking-tight text-ink">
                    {item.title}
                  </h3>
                  <p className="mt-2 text-xs leading-relaxed text-ink-secondary">
                    {item.body}
                  </p>
                </article>
              ))}
            </div>
          </div>
        </section>

        <section
          id="workflow"
          aria-labelledby="workflow-heading"
          className="mx-auto max-w-7xl px-4 py-16 sm:px-6 lg:px-8 lg:py-20"
        >
          <div className="grid gap-10 lg:grid-cols-[0.9fr_1.1fr] lg:items-start">
            <div>
              <p className="text-xs font-semibold uppercase tracking-[0.18em] text-accent">
                Workflow
              </p>
              <h2
                id="workflow-heading"
                className="mt-3 text-balance text-3xl font-semibold tracking-tight sm:text-4xl"
              >
                Three steps from tensor to signed report.
              </h2>
              <p className="mt-3 max-w-md text-pretty text-sm leading-relaxed text-ink-secondary sm:text-base">
                No hidden state. Each stage of the pipeline is visible, retryable
                and logged, so a clinician can see exactly what the model saw.
              </p>

              <div className="mt-8 flex items-center gap-3 rounded-lg border border-line bg-surface p-4">
                <span className="flex h-9 w-9 items-center justify-center rounded-md bg-accent-soft text-accent">
                  <Lock className="h-4 w-4" aria-hidden="true" />
                </span>
                <p className="text-xs leading-relaxed text-ink-secondary">
                  Uploads are validated before inference. Tokens stay in memory,
                  never in a URL.
                </p>
              </div>
            </div>

            <ol className="space-y-3">
              {WORKFLOW.map((item) => (
                <li
                  key={item.step}
                  className="flex gap-4 rounded-lg border border-line bg-surface p-5"
                >
                  <span className="tabular flex h-10 w-12 shrink-0 items-center justify-center rounded-md border border-line bg-subtle font-mono text-xs font-semibold text-accent">
                    {item.step}
                  </span>
                  <div>
                    <h3 className="text-sm font-semibold tracking-tight text-ink">
                      {item.title}
                    </h3>
                    <p className="mt-1.5 text-xs leading-relaxed text-ink-secondary">
                      {item.body}
                    </p>
                  </div>
                </li>
              ))}
            </ol>
          </div>
        </section>

        <section
          id="security"
          aria-labelledby="security-heading"
          className="border-y border-line bg-surface/60"
        >
          <div className="mx-auto grid max-w-7xl gap-10 px-4 py-16 sm:px-6 lg:grid-cols-2 lg:items-center lg:px-8 lg:py-20">
            <div>
              <p className="text-xs font-semibold uppercase tracking-[0.18em] text-accent">
                Security
              </p>
              <h2
                id="security-heading"
                className="mt-3 text-balance text-3xl font-semibold tracking-tight sm:text-4xl"
              >
                Clinical data deserves clinical-grade defaults.
              </h2>
              <p className="mt-3 text-pretty text-sm leading-relaxed text-ink-secondary sm:text-base">
                The API is stateless by design, credentials are hashed with BCrypt,
                and every sensitive route is rate limited. Structured logs carry a
                request id — never a password or token.
              </p>

              <ul className="mt-6 grid gap-2.5 sm:grid-cols-2">
                {SECURITY_POINTS.map((point) => (
                  <li
                    key={point}
                    className="flex items-start gap-2 text-xs text-ink-secondary"
                  >
                    <Check
                      className="mt-0.5 h-3.5 w-3.5 shrink-0 text-success"
                      aria-hidden="true"
                    />
                    {point}
                  </li>
                ))}
              </ul>
            </div>

            <div className="glass-panel rounded-xl p-6 shadow-md">
              <div className="flex items-center justify-between gap-4">
                <div>
                  <p className="text-xs font-medium uppercase tracking-wide text-ink-muted">
                    Session
                  </p>
                  <p className="mt-1 text-sm font-semibold text-ink">
                    Workspace access
                  </p>
                </div>
                <span className="inline-flex items-center gap-1.5 rounded-full border border-success/30 bg-success-soft px-2.5 py-1 text-[11px] font-medium text-success">
                  <span className="h-1.5 w-1.5 rounded-full bg-success" aria-hidden="true" />
                  Protected
                </span>
              </div>

              <dl className="mt-5 space-y-3 border-t border-line pt-5 text-xs">
                {[
                  ["Session model", "Stateless JWT"],
                  ["Password at rest", "BCrypt"],
                  ["Transport", "HTTPS + CORS allowlist"],
                  ["Audit trail", "Request id per call"],
                ].map(([term, value]) => (
                  <div key={term} className="flex items-center justify-between gap-4">
                    <dt className="text-ink-muted">{term}</dt>
                    <dd className="font-medium text-ink">{value}</dd>
                  </div>
                ))}
              </dl>
            </div>
          </div>
        </section>

        <section className="mx-auto max-w-7xl px-4 py-16 sm:px-6 lg:px-8 lg:py-20">
          <div className="relative overflow-hidden rounded-xl border border-accent/25 bg-[radial-gradient(ellipse_at_top,var(--accent-soft),var(--bg-surface)_70%)] px-6 py-12 text-center sm:px-12">
            <div
              aria-hidden="true"
              className="pointer-events-none absolute inset-0 grid-noise opacity-30"
            />
            <div className="relative">
              <h2 className="text-balance text-3xl font-semibold tracking-tight sm:text-4xl">
                Bring a night of EEG. Leave with a report.
              </h2>
              <p className="mx-auto mt-3 max-w-xl text-pretty text-sm leading-relaxed text-ink-secondary sm:text-base">
                Create a workspace, upload a recording and follow the pipeline from
                first epoch to printable summary.
              </p>
              <div className="mt-7 flex flex-wrap items-center justify-center gap-3">
                <Link to={primaryHref}>
                  <Button size="lg">
                    {user?._id ? "Open dashboard" : "Create an account"}
                    <ArrowRight className="h-4 w-4" aria-hidden="true" />
                  </Button>
                </Link>
                {!user?._id && (
                  <Link to="/login">
                    <Button variant="outline" size="lg">
                      Sign in
                    </Button>
                  </Link>
                )}
              </div>
              <p className="mt-5 text-[11px] text-ink-muted">
                Research and clinical review workspace. Not a substitute for
                physician diagnosis.
              </p>
            </div>
          </div>
        </section>
      </main>

      <footer className="relative z-10 border-t border-line">
        <div className="mx-auto flex max-w-7xl flex-col gap-4 px-4 py-8 sm:flex-row sm:items-center sm:justify-between sm:px-6 lg:px-8">
          <div className="flex items-center gap-3">
            <img src="/logo.svg" alt="" aria-hidden="true" className="h-7 w-7 rounded-md" />
            <div>
              <p className="text-xs font-semibold text-ink">SleepSense AI</p>
              <p className="text-[11px] text-ink-muted">
                Polysomnography analytics platform
              </p>
            </div>
          </div>
          <div className="flex flex-wrap items-center gap-4 text-[11px] text-ink-muted">
            <a href="#platform" className="hover:text-ink">
              Platform
            </a>
            <a href="#workflow" className="hover:text-ink">
              Workflow
            </a>
            <a href="#security" className="hover:text-ink">
              Security
            </a>
            <span aria-hidden="true" className={cn("hidden sm:block", "text-line-strong")}>
              |
            </span>
            <span>© {new Date().getFullYear()} SleepSense AI</span>
          </div>
        </div>
      </footer>
    </div>
  );
};

export default LandingPage;
