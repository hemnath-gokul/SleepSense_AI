import { useEffect, useMemo, useRef } from "react";
import { useFrame } from "@react-three/fiber";
import * as THREE from "three";

interface BrainMeshProps {
  accent: string;
  animate: boolean;
}

const NEURAL_DETAIL = 4;

/**
 * Procedural “neural mesh” brain. No external model or texture is loaded,
 * which keeps the lazy 3D chunk small and makes the scene deterministic.
 */
export const BrainMesh = ({ accent, animate }: BrainMeshProps) => {
  const group = useRef<THREE.Group>(null);
  const inner = useRef<THREE.Group>(null);
  const baseRotation = useRef(0);

  const geometry = useMemo(() => {
    const geo = new THREE.IcosahedronGeometry(1.42, NEURAL_DETAIL);
    const position = geo.attributes.position as THREE.BufferAttribute;
    const vertex = new THREE.Vector3();

    for (let i = 0; i < position.count; i += 1) {
      vertex.fromBufferAttribute(position, i);
      const displacement =
        1 +
        0.09 * Math.sin(vertex.x * 3.4) +
        0.07 * Math.cos(vertex.y * 4.6) +
        0.05 * Math.sin(vertex.z * 5.2);
      vertex.multiplyScalar(displacement);
      // A gentle flattening at the base reads as a brain rather than a sphere.
      if (vertex.y < -0.25) vertex.y *= 0.82;
      position.setXYZ(i, vertex.x, vertex.y, vertex.z);
    }

    geo.computeVertexNormals();
    return geo;
  }, []);

  useEffect(() => () => geometry.dispose(), [geometry]);

  useFrame((state, delta) => {
    const dt = Math.min(delta, 0.05);
    if (animate) baseRotation.current += dt * 0.11;

    const pointerX = animate ? state.pointer.x : 0;
    const pointerY = animate ? state.pointer.y : 0;

    if (group.current) {
      group.current.rotation.y = baseRotation.current + pointerX * 0.3;
      group.current.rotation.x = -pointerY * 0.2;
      group.current.position.y = animate
        ? Math.sin(state.clock.elapsedTime * 0.55) * 0.045
        : 0;
    }

    if (inner.current && animate) {
      inner.current.rotation.y -= dt * 0.16;
      inner.current.rotation.z = Math.sin(state.clock.elapsedTime * 0.3) * 0.08;
    }
  });

  return (
    <group ref={group}>
      {/* Soft inner volume */}
      <mesh scale={0.97}>
        <icosahedronGeometry args={[1.4, 2]} />
        <meshBasicMaterial
          color={accent}
          transparent
          opacity={0.035}
          depthWrite={false}
        />
      </mesh>

      {/* Wireframe shell */}
      <mesh geometry={geometry}>
        <meshBasicMaterial
          color={accent}
          wireframe
          transparent
          opacity={0.16}
          blending={THREE.AdditiveBlending}
          depthWrite={false}
        />
      </mesh>

      {/* Neural nodes */}
      <points geometry={geometry}>
        <pointsMaterial
          color={accent}
          size={0.021}
          sizeAttenuation
          transparent
          opacity={0.9}
          blending={THREE.AdditiveBlending}
          depthWrite={false}
        />
      </points>

      <group ref={inner}>
        {/* Orbiting neural rings */}
        <mesh rotation={[Math.PI / 2.4, 0.2, 0.4]} scale={1.58}>
          <torusGeometry args={[1, 0.004, 6, 160]} />
          <meshBasicMaterial
            color={accent}
            transparent
            opacity={0.22}
            blending={THREE.AdditiveBlending}
            depthWrite={false}
          />
        </mesh>
        <mesh rotation={[Math.PI / 1.8, -0.4, -0.2]} scale={1.82}>
          <torusGeometry args={[1, 0.003, 6, 160]} />
          <meshBasicMaterial
            color={accent}
            transparent
            opacity={0.14}
            blending={THREE.AdditiveBlending}
            depthWrite={false}
          />
        </mesh>
        <mesh rotation={[Math.PI / 3, 0.8, 0.1]} scale={2.08}>
          <torusGeometry args={[1, 0.0025, 6, 160]} />
          <meshBasicMaterial
            color={accent}
            transparent
            opacity={0.09}
            blending={THREE.AdditiveBlending}
            depthWrite={false}
          />
        </mesh>
      </group>
    </group>
  );
};
