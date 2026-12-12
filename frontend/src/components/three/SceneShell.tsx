import {
  Component,
  Suspense,
  lazy,
  useEffect,
  useState,
  type ReactNode,
} from "react";
import { cn } from "../../utils/cn";
import { SceneFallback } from "./SceneFallback";
import { useSceneGuard } from "./useSceneGuard";

const Scene3D = lazy(() => import("./Scene3D"));

interface SceneBoundaryProps {
  fallback: ReactNode;
  children: ReactNode;
}

/**
 * If the GPU context is lost or the scene throws, drop to the static preview
 * instead of taking the page down.
 */
class SceneBoundary extends Component<
  SceneBoundaryProps,
  { failed: boolean }
> {
  state = { failed: false };

  static getDerivedStateFromError() {
    return { failed: true };
  }

  componentDidCatch(error: unknown) {
    if (import.meta.env.DEV) {
      console.warn("3D scene disabled, using static preview.", error);
    }
  }

  render() {
    return this.state.failed ? this.props.fallback : this.props.children;
  }
}

interface SceneShellProps {
  variant?: "hero" | "auth";
  className?: string;
}

export const SceneShell = ({ variant = "hero", className }: SceneShellProps) => {
  const guard = useSceneGuard();
  const [idleReady, setIdleReady] = useState(false);

  // The three.js chunk is large. Mount it after the browser is idle so it
  // never competes with the hero copy for the largest contentful paint.
  useEffect(() => {
    if (!guard.canRender) {
      setIdleReady(false);
      return undefined;
    }

    let idleHandle: number | undefined;
    let timeoutHandle: number | undefined;

    if (typeof window.requestIdleCallback === "function") {
      idleHandle = window.requestIdleCallback(() => setIdleReady(true), {
        timeout: 1600,
      });
    } else {
      timeoutHandle = window.setTimeout(() => setIdleReady(true), 900);
    }

    return () => {
      if (idleHandle !== undefined) window.cancelIdleCallback(idleHandle);
      if (timeoutHandle !== undefined) window.clearTimeout(timeoutHandle);
    };
  }, [guard.canRender]);

  if (!guard.checked || !guard.canRender || !idleReady) {
    return (
      <div className={cn("h-full w-full", className)}>
        <SceneFallback variant={variant} />
      </div>
    );
  }

  return (
    <div className={cn("h-full w-full", className)} aria-hidden="true">
      <SceneBoundary fallback={<SceneFallback variant={variant} />}>
        <Suspense fallback={<SceneFallback variant={variant} />}>
          <Scene3D variant={variant} />
        </Suspense>
      </SceneBoundary>
    </div>
  );
};
