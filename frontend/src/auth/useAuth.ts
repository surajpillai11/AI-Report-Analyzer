import { useContext } from 'react';
import { AuthContext, type AuthState } from './AuthContext';

export function useAuth(): AuthState {
  const context = useContext(AuthContext);
  if (!context) {
    // A clear failure beats the alternative: a default context value that silently reports
    // "not signed in" and makes a missing provider look like an auth bug.
    throw new Error('useAuth must be used inside an <AuthProvider>');
  }
  return context;
}
