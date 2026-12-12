import {
  createContext,
  useCallback,
  useContext,
  useState,
  type ReactNode,
} from "react";
import type { AnalysisSession } from "../types";
import { SLEEP_STAGES } from "../utils/sleepStages";

const SESSION_META_KEY = "sleepsense_active_session_meta";

interface AnalysisSessionContextValue {
  session: AnalysisSession | null;
  setSession: (next: AnalysisSession | null) => void;
  cycleEpochStage: (epochIndex: number) => void;
}

const AnalysisSessionContext = createContext<AnalysisSessionContextValue | null>(
  null
);

const loadStoredSessionMeta = (): AnalysisSession | null => {
  try {
    const raw = sessionStorage.getItem(SESSION_META_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as AnalysisSession;
    return { ...parsed, samples: [] };
  } catch {
    return null;
  }
};

export const AnalysisSessionProvider = ({
  children,
}: {
  children: ReactNode;
}) => {
  const [session, setSessionState] = useState<AnalysisSession | null>(() =>
    loadStoredSessionMeta()
  );

  const setSession = useCallback((next: AnalysisSession | null) => {
    setSessionState(next);
    try {
      if (!next) {
        sessionStorage.removeItem(SESSION_META_KEY);
      } else {
        // Persist lightweight summary metadata without multi-MB waveform arrays
        const meta: AnalysisSession = { ...next, samples: [] };
        sessionStorage.setItem(SESSION_META_KEY, JSON.stringify(meta));
      }
    } catch {
      // Ignore storage quota issues safely
    }
  }, []);

  const cycleEpochStage = useCallback((epochIndex: number) => {
    setSessionState((prev) => {
      if (!prev || epochIndex < 0 || epochIndex >= prev.predictions.length) {
        return prev;
      }
      const nextPredictions = prev.predictions.map((stageId, idx) =>
        idx === epochIndex ? (stageId + 1) % SLEEP_STAGES.length : stageId
      );
      return { ...prev, predictions: nextPredictions };
    });
  }, []);

  return (
    <AnalysisSessionContext.Provider
      value={{ session, setSession, cycleEpochStage }}
    >
      {children}
    </AnalysisSessionContext.Provider>
  );
};

export const useAnalysisSession = (): AnalysisSessionContextValue => {
  const ctx = useContext(AnalysisSessionContext);
  if (!ctx) {
    throw new Error(
      "useAnalysisSession must be used inside AnalysisSessionProvider"
    );
  }
  return ctx;
};
