import { useRef, useState } from 'react';
import { Link } from 'react-router';
import { UPLOAD_ACCEPT, validateUpload } from '../api/documents';
import { Button } from '../components/Button';
import { EmptyState } from '../components/EmptyState';
import { ErrorBanner } from '../components/ErrorBanner';
import { Spinner } from '../components/Spinner';
import { StatusBadge } from '../components/StatusBadge';
import {
  useDeleteDocument,
  useDocumentsPage,
  useUploadDocument,
} from '../hooks/useDocuments';
import { formatBytes, formatRelative } from '../lib/format';
import { describeError } from '../lib/problem';

export function DocumentsPage() {
  const [page, setPage] = useState(0);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [progress, setProgress] = useState<number | null>(null);
  const [dragging, setDragging] = useState(false);
  const fileInputRef = useRef<HTMLInputElement>(null);

  const { data, isLoading, isError, error: queryError } = useDocumentsPage(page);
  const upload = useUploadDocument();
  const remove = useDeleteDocument();

  async function handleFile(file: File) {
    setError(null);
    setNotice(null);

    const validation = validateUpload(file);
    if (!validation.ok) {
      setError(validation.reason ?? 'That file cannot be uploaded.');
      return;
    }

    setProgress(0);
    try {
      const result = await upload.mutateAsync({ file, onProgress: setProgress });
      setNotice(
        result.duplicate
          ? `"${file.name}" was already uploaded, so we reused the existing copy.`
          : `"${file.name}" is uploading and will be processed in the background.`,
      );
    } catch (caught) {
      setError(describeError(caught, 'Upload failed.'));
    } finally {
      setProgress(null);
      // Reset the input so selecting the same file twice still fires a change event.
      if (fileInputRef.current) fileInputRef.current.value = '';
    }
  }

  async function handleDelete(id: string, filename: string) {
    if (!window.confirm(`Delete "${filename}"? This removes its text and embeddings too.`)) {
      return;
    }
    setError(null);
    try {
      await remove.mutateAsync(id);
    } catch (caught) {
      setError(describeError(caught, 'Could not delete that document.'));
    }
  }

  const documents = data?.content ?? [];

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold tracking-tight text-slate-900">Documents</h1>
        <p className="mt-1 text-sm text-slate-500">
          Upload a report, then summarise it or ask questions grounded in its contents.
        </p>
      </div>

      {/* Drop zone. A label wrapping a hidden input keeps it keyboard-accessible for free -
          a div with an onClick handler is not reachable by tab or activatable by Enter. */}
      <label
        onDragOver={(e) => {
          e.preventDefault();
          setDragging(true);
        }}
        onDragLeave={() => setDragging(false)}
        onDrop={(e) => {
          e.preventDefault();
          setDragging(false);
          const file = e.dataTransfer.files[0];
          if (file) void handleFile(file);
        }}
        className={`flex cursor-pointer flex-col items-center justify-center gap-2 rounded-xl
          border-2 border-dashed px-6 py-10 text-center transition-colors ${
            dragging
              ? 'border-brand-500 bg-brand-50'
              : 'border-slate-300 bg-white hover:border-brand-400 hover:bg-slate-50'
          }`}
      >
        <input
          ref={fileInputRef}
          type="file"
          className="sr-only"
          accept={UPLOAD_ACCEPT}
          onChange={(e) => {
            const file = e.target.files?.[0];
            if (file) void handleFile(file);
          }}
        />
        {progress === null ? (
          <>
            <span className="text-sm font-medium text-slate-700">
              Drop a report here, or click to choose one
            </span>
            <span className="text-xs text-slate-500">
              PDF, Word, Excel, PowerPoint, text, Markdown or CSV &middot; up to 25 MB
            </span>
          </>
        ) : (
          <div className="w-full max-w-xs">
            <div className="mb-2 flex items-center justify-center gap-2 text-sm text-slate-600">
              <Spinner className="size-4 text-brand-600" />
              Uploading {progress}%
            </div>
            <div className="h-1.5 w-full overflow-hidden rounded-full bg-slate-200">
              <div
                className="h-full rounded-full bg-brand-600 transition-[width]"
                style={{ width: `${progress}%` }}
              />
            </div>
          </div>
        )}
      </label>

      {error && <ErrorBanner message={error} onDismiss={() => setError(null)} />}

      {notice && (
        <div
          role="status"
          className="rounded-lg border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm
            text-emerald-800"
        >
          {notice}
        </div>
      )}

      <div className="card overflow-hidden">
        {isLoading ? (
          <div className="flex items-center justify-center gap-2 py-14 text-sm text-slate-500">
            <Spinner className="size-4 text-brand-600" />
            Loading documents
          </div>
        ) : isError ? (
          <div className="p-4">
            <ErrorBanner message={describeError(queryError, 'Could not load your documents.')} />
          </div>
        ) : documents.length === 0 ? (
          <EmptyState
            title="No documents yet"
            description="Upload your first report above to get started."
          />
        ) : (
          <table className="w-full text-sm">
            <thead className="border-b border-slate-200 bg-slate-50 text-left text-xs
              font-semibold uppercase tracking-wide text-slate-500">
              <tr>
                <th className="px-4 py-3">Document</th>
                <th className="px-4 py-3">Status</th>
                <th className="px-4 py-3">Chunks</th>
                <th className="px-4 py-3">Uploaded</th>
                <th className="px-4 py-3 text-right">Actions</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {documents.map((doc) => (
                <tr key={doc.id} className="hover:bg-slate-50/70">
                  <td className="px-4 py-3">
                    <Link
                      to={`/documents/${doc.id}`}
                      className="font-medium text-slate-900 hover:text-brand-700"
                    >
                      {doc.filename}
                    </Link>
                    <div className="text-xs text-slate-500">{formatBytes(doc.sizeBytes)}</div>
                    {/* Surfacing failureReason is the difference between a user who can fix
                        their input and one who files a bug report. */}
                    {doc.status === 'FAILED' && doc.failureReason && (
                      <div className="mt-1 text-xs text-red-600">{doc.failureReason}</div>
                    )}
                  </td>
                  <td className="px-4 py-3">
                    <StatusBadge status={doc.status} />
                  </td>
                  <td className="px-4 py-3 text-slate-600">{doc.chunkCount ?? '-'}</td>
                  <td className="px-4 py-3 text-slate-500">{formatRelative(doc.createdAt)}</td>
                  <td className="px-4 py-3">
                    <div className="flex items-center justify-end gap-2">
                      <Link
                        to={`/documents/${doc.id}`}
                        className="rounded-lg px-2.5 py-1.5 text-sm font-medium text-brand-600
                          hover:bg-brand-50"
                      >
                        Open
                      </Link>
                      <Button
                        variant="dangerGhost"
                        onClick={() => void handleDelete(doc.id, doc.filename)}
                      >
                        Delete
                      </Button>
                    </div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      {data && data.totalPages > 1 && (
        <div className="flex items-center justify-between text-sm text-slate-600">
          <span>
            Page {data.page + 1} of {data.totalPages} &middot; {data.totalElements} documents
          </span>
          <div className="flex gap-2">
            <Button
              variant="secondary"
              disabled={data.page === 0}
              onClick={() => setPage((p) => Math.max(0, p - 1))}
            >
              Previous
            </Button>
            <Button
              variant="secondary"
              disabled={data.page >= data.totalPages - 1}
              onClick={() => setPage((p) => p + 1)}
            >
              Next
            </Button>
          </div>
        </div>
      )}
    </div>
  );
}
