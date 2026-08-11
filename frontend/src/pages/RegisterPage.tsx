import { useState } from 'react';
import { Link, Navigate, useNavigate } from 'react-router';
import { MIN_PASSWORD_LENGTH } from '../api/auth';
import { useAuth } from '../auth/useAuth';
import { Button } from '../components/Button';
import { ErrorBanner } from '../components/ErrorBanner';
import { describeError } from '../lib/problem';

export function RegisterPage() {
  const { user, register } = useAuth();
  const navigate = useNavigate();

  const [email, setEmail] = useState('');
  const [displayName, setDisplayName] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  if (user) {
    return <Navigate to="/documents" replace />;
  }

  const passwordTooShort = password.length > 0 && password.length < MIN_PASSWORD_LENGTH;

  async function handleSubmit(event: React.FormEvent) {
    event.preventDefault();
    setError(null);

    // Checked here as well as by the input's minLength so the message is identical to the
    // backend rule and the user is never told "12 characters" by one layer and "8" by another.
    if (password.length < MIN_PASSWORD_LENGTH) {
      setError(`Password must be at least ${MIN_PASSWORD_LENGTH} characters.`);
      return;
    }

    setSubmitting(true);
    try {
      await register(email.trim(), password, displayName);
      navigate('/documents', { replace: true });
    } catch (caught) {
      setError(describeError(caught, 'Could not create your account.'));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div className="flex min-h-screen items-center justify-center px-4">
      <div className="card w-full max-w-sm p-7">
        <h1 className="text-xl font-semibold tracking-tight text-slate-900">Create account</h1>
        <p className="mt-1 mb-6 text-sm text-slate-500">Your documents stay private to you.</p>

        {error && (
          <div className="mb-4">
            <ErrorBanner message={error} onDismiss={() => setError(null)} />
          </div>
        )}

        <form onSubmit={handleSubmit} className="space-y-4">
          <div>
            <label htmlFor="email" className="label">
              Email
            </label>
            <input
              id="email"
              type="email"
              className="input"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              required
              autoComplete="email"
              autoFocus
            />
          </div>

          <div>
            <label htmlFor="displayName" className="label">
              Display name <span className="font-normal text-slate-400">(optional)</span>
            </label>
            <input
              id="displayName"
              type="text"
              className="input"
              value={displayName}
              onChange={(e) => setDisplayName(e.target.value)}
              maxLength={120}
              autoComplete="name"
            />
          </div>

          <div>
            <label htmlFor="password" className="label">
              Password
            </label>
            <input
              id="password"
              type="password"
              className="input"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              required
              minLength={MIN_PASSWORD_LENGTH}
              maxLength={128}
              autoComplete="new-password"
              aria-describedby="password-hint"
            />
            <p
              id="password-hint"
              className={`mt-1.5 text-xs ${passwordTooShort ? 'text-red-600' : 'text-slate-500'}`}
            >
              At least {MIN_PASSWORD_LENGTH} characters.
              {passwordTooShort && ` ${MIN_PASSWORD_LENGTH - password.length} to go.`}
            </p>
          </div>

          <Button type="submit" loading={submitting} className="w-full">
            Create account
          </Button>
        </form>

        <p className="mt-5 text-center text-sm text-slate-500">
          Already registered?{' '}
          <Link to="/login" className="font-medium text-brand-600 hover:text-brand-700">
            Sign in
          </Link>
        </p>
      </div>
    </div>
  );
}
