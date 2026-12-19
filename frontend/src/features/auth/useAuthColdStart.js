import { useEffect, useState } from 'react';
import { warmUpBackendQuietly } from '../../api/client';

const COLD_START_HINT_DELAY_MS = 3000;

export function resolveAuthErrorMessage(err, fallbackMessage) {
  if (err?.response?.data?.message) {
    return err.response.data.message;
  }
  if (!err?.response) {
    return 'The server is still waking up or unreachable. Please wait a few seconds and try again.';
  }
  return fallbackMessage;
}

export function useAuthColdStart(submitting) {
  const [slowWakeup, setSlowWakeup] = useState(false);

  useEffect(() => {
    warmUpBackendQuietly();
  }, []);

  useEffect(() => {
    if (!submitting) {
      setSlowWakeup(false);
      return undefined;
    }
    const timer = window.setTimeout(() => setSlowWakeup(true), COLD_START_HINT_DELAY_MS);
    return () => window.clearTimeout(timer);
  }, [submitting]);

  return slowWakeup;
}
