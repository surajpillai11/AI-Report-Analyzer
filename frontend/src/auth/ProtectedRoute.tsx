import type { ReactNode } from 'react';
import { Navigate, useLocation } from 'react-router';
import { useAuth } from './useAuth';
import { FullPageSpinner } from '../components/Spinner';

/**
 * Gates authenticated routes.
 *
 * The `initialising` check is the part that is easy to omit and important to keep: on a hard
 * reload the session-restore round trip has not finished yet, so `user` is briefly null.
 * Redirecting during that window bounces an authenticated user to the login screen on every
 * refresh, which reads as a broken session.
 */
export function ProtectedRoute({ children }: { children: ReactNode }) {
  const { user, initialising } = useAuth();
  const location = useLocation();

  if (initialising) {
    return <FullPageSpinner label="Restoring your session" />;
  }

  if (!user) {
    // `state.from` lets the login page send the user back where they were headed.
    return <Navigate to="/login" replace state={{ from: location.pathname }} />;
  }

  return <>{children}</>;
}
