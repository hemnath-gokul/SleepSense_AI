import { useEffect, useState } from "react";

interface NavigatorWithMemory extends Navigator {
  deviceMemory?: number;
}

export interface SceneGuardState {
  checked: boolean;
  canRender: boolean;
  reducedMotion: boolean;
  reason: "ready" | "reduced-motion" | "no-webgl" | "low-power";
}

const SAFE_STATE: SceneGuardState = {
  checked: false,
  canRender: false,
  reducedMotion: false,
  reason: "ready",
};

const supportsWebGL = (): boolean => {
  if (typeof window === "undefined") return false;
  try {
    const canvas = document.createElement("canvas");
    const context =
      canvas.getContext("webgl2") ?? canvas.getContext("webgl");
    if (!context) return false;
    context.getExtension("WEBGL_lose_context")?.loseContext();
    return true;
  } catch {
    return false;
  }
};

/**
 * Decides whether the WebGL scene may render at all.
 * Static fallback is used for reduced motion, missing WebGL, mobile,
 * and low-memory / low-core devices.
 */
export const useSceneGuard = (): SceneGuardState => {
  const [state, setState] = useState<SceneGuardState>(SAFE_STATE);

  useEffect(() => {
    if (typeof window === "undefined") return;

    const reducedMotion = window.matchMedia(
      "(prefers-reduced-motion: reduce)"
    ).matches;
    const coarsePointer = window.matchMedia("(pointer: coarse)").matches;
    const memory = (navigator as NavigatorWithMemory).deviceMemory;
    const cores = navigator.hardwareConcurrency ?? 8;
    const lowPower =
      coarsePointer ||
      window.innerWidth < 640 ||
      (typeof memory === "number" && memory <= 4) ||
      cores <= 4;

    if (reducedMotion) {
      setState({
        checked: true,
        canRender: false,
        reducedMotion: true,
        reason: "reduced-motion",
      });
      return;
    }

    if (!supportsWebGL()) {
      setState({
        checked: true,
        canRender: false,
        reducedMotion: false,
        reason: "no-webgl",
      });
      return;
    }

    if (lowPower) {
      setState({
        checked: true,
        canRender: false,
        reducedMotion: false,
        reason: "low-power",
      });
      return;
    }

    setState({
      checked: true,
      canRender: true,
      reducedMotion: false,
      reason: "ready",
    });
  }, []);

  return state;
};
