import { useEffect, useState } from "react";
import { Canvas } from "@react-three/fiber";
import { BrainMesh } from "./BrainMesh";
import { EegRibbon } from "./EegRibbon";

type SceneVariant = "hero" | "auth";

interface Scene3DProps {
  variant?: SceneVariant;
}

/**
 * Reads a design token as a concrete color and keeps it in sync when the
 * theme class changes. Keeps the 3D scene inside the token system instead of
 * hard-coding a second palette.
 */
const useCssColor = (token: string): string | null => {
  const [value, setValue] = useState<string | null>(null);

  useEffect(() => {
    const read = () => {
      const next = getComputedStyle(document.documentElement)
        .getPropertyValue(token)
        .trim();
      if (next) setValue(next);
    };

    read();

    const observer = new MutationObserver(read);
    observer.observe(document.documentElement, {
      attributes: true,
      attributeFilter: ["class"],
    });

    return () => observer.disconnect();
  }, [token]);

  return value;
};

const Scene3D = ({ variant = "hero" }: Scene3DProps) => {
  const accent = useCssColor("--accent");
  const isAuth = variant === "auth";

  if (!accent) return null;

  return (
    <Canvas
      dpr={[1, 1.5]}
      camera={{
        position: [0, 0.15, isAuth ? 6.4 : 5.8],
        fov: isAuth ? 44 : 42,
      }}
      gl={{
        antialias: true,
        alpha: true,
        powerPreference: "high-performance",
      }}
      aria-hidden="true"
      style={{ width: "100%", height: "100%" }}
    >
      <ambientLight intensity={0.7} />
      <pointLight position={[4, 3, 5]} intensity={1.1} color={accent} />
      <pointLight position={[-4, -2, -3]} intensity={0.4} color={accent} />

      <group
        position={[0, isAuth ? 0.15 : 0.2, 0]}
        scale={isAuth ? 0.9 : 1.02}
      >
        <BrainMesh accent={accent} animate />
        <EegRibbon accent={accent} animate />
      </group>
    </Canvas>
  );
};

export default Scene3D;
