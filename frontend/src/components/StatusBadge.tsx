import type { DocumentStatus } from '../api/types';
import { Spinner } from './Spinner';

/**
 * Renders the ingestion state machine so the pipeline is legible to the user.
 *
 * Because upload returns 202 and processing is asynchronous, this badge is the only thing
 * telling someone whether their document is usable yet. Collapsing every non-ready state into
 * a generic "Processing" would hide where a slow document is actually spending its time, which
 * is the first question anyone asks.
 */
const STYLES: Record<DocumentStatus, { label: string; className: string; busy: boolean }> = {
  UPLOADED: { label: 'Queued', className: 'bg-slate-100 text-slate-600', busy: true },
  EXTRACTING: { label: 'Extracting text', className: 'bg-amber-100 text-amber-800', busy: true },
  CHUNKING: { label: 'Chunking', className: 'bg-amber-100 text-amber-800', busy: true },
  EMBEDDING: { label: 'Embedding', className: 'bg-indigo-100 text-indigo-800', busy: true },
  READY: { label: 'Ready', className: 'bg-emerald-100 text-emerald-800', busy: false },
  FAILED: { label: 'Failed', className: 'bg-red-100 text-red-800', busy: false },
};

export function StatusBadge({ status }: { status: DocumentStatus }) {
  const style = STYLES[status];

  return (
    <span
      className={`inline-flex items-center gap-1.5 rounded-full px-2.5 py-1 text-xs font-medium
        ${style.className}`}
    >
      {style.busy && <Spinner className="size-3" />}
      {style.label}
    </span>
  );
}
