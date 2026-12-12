import { useEffect, useMemo, useRef } from "react";
import { useFrame } from "@react-three/fiber";
import * as THREE from "three";

interface EegRibbonProps {
  accent: string;
  animate: boolean;
}

const POINT_COUNT = 280;

/**
 * A stylised EEG trace drawn in 3D. Built from a single line geometry so the
 * cost stays flat regardless of viewport size.
 */
export const EegRibbon = ({ accent, animate }: EegRibbonProps) => {
  const group = useRef<THREE.Group>(null);

  const { geometry, echo, line } = useMemo(() => {
    const points: THREE.Vector3[] = [];

    for (let i = 0; i < POINT_COUNT; i += 1) {
      const t = i / (POINT_COUNT - 1);
      const envelope = 0.45 + 0.55 * Math.sin(t * Math.PI);
      const y =
        (Math.sin(t * Math.PI * 8) * 0.16 +
          Math.sin(t * Math.PI * 19.5) * 0.055 +
          Math.sin(t * Math.PI * 3.2) * 0.22) *
        envelope;

      points.push(
        new THREE.Vector3(
          (t - 0.5) * 5.6,
          y,
          Math.sin(t * Math.PI * 2) * 0.42
        )
      );
    }

    const geo = new THREE.BufferGeometry().setFromPoints(points);
    const material = new THREE.LineBasicMaterial({
      color: accent,
      transparent: true,
      opacity: 0.6,
      blending: THREE.AdditiveBlending,
      depthWrite: false,
    });

    const primary = new THREE.Line(geo, material);
    const ghost = primary.clone();
    ghost.position.set(0, -0.16, -0.35);

    return { geometry: geo, echo: ghost, line: primary };
  }, [accent]);

  useEffect(
    () => () => {
      geometry.dispose();
      (line.material as THREE.Material).dispose();
    },
    [geometry, line]
  );

  useFrame((state, delta) => {
    if (!group.current) return;
    const dt = Math.min(delta, 0.05);

    if (animate) {
      group.current.rotation.y = Math.sin(state.clock.elapsedTime * 0.18) * 0.16;
      group.current.position.y =
        -1.5 + Math.sin(state.clock.elapsedTime * 0.5) * 0.035;
      group.current.rotation.z += dt * 0.004;
    } else {
      group.current.rotation.y = 0;
      group.current.position.y = -1.5;
    }
  });

  return (
    <group ref={group} position={[0, -1.5, 0.15]}>
      <primitive object={line} />
      <primitive object={echo} />
    </group>
  );
};
