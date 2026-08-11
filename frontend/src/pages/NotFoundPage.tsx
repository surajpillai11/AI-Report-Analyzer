import { Link } from 'react-router';

export function NotFoundPage() {
  return (
    <div className="flex min-h-[60vh] flex-col items-center justify-center gap-3 text-center">
      <h1 className="text-2xl font-semibold text-slate-900">Page not found</h1>
      <p className="text-sm text-slate-500">That page does not exist.</p>
      <Link to="/documents" className="text-sm font-medium text-brand-600 hover:text-brand-700">
        Back to documents
      </Link>
    </div>
  );
}
