import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { createConversation } from '../api/chat';
import { generateSummary, getLatestSummary } from '../api/summaries';
import { Button } from '../components/Button';
import { EmptyState } from '../components/EmptyState';
import { ErrorBanner } from '../components/ErrorBanner';
import { Spinner } from '../components/Spinner';
import { StatusBadge } from '../components/StatusBadge';
import { useDocument } from '../hooks/useDocuments';
import { formatBytes, formatDateTime, stripExtension } from '../lib/format';
import { describeError } from '../lib/problem';

function BulletList({ title, items }: { title: string; items: string[] }) {
  if (items.length === 0) return null;
  return (
    <section>
      <h3 className="mb-2 text-sm font-semibold text-slate-800">{title}</h3>
      <ul className="space-y-1.5">
        {items.map((item, index) => (
          <li key={index} className="flex gap-2 text-sm text-slate-700">
            <span className="mt-2 size-1.5 shrink-0 rounded-full bg-brand-500" />
            <span>{item}</span>
          </li>
        ))}
      </ul>
    </section>
  );
}

export function DocumentDetailPage() {
  const { documentId } = useParams<{ documentId: string }>();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [error, setError] = useState<string | null>(null);

  const { data: doc, isLoading, isError, error: docError } = useDocument(documentId);

  const summaryQuery = useQuery({
    queryKey: ['summary', documentId],
    queryFn: () => getLatestSummary(documentId as string),
    // Asking for a summary before ingestion completes returns 409 by design, so the request is
    // simply not made until the document is READY.
    enabled: Boolean(documentId) && doc?.status === 'READY',
  });

  const generate = useMutation({
    mutationFn: (force: boolean) => generateSummary(documentId as string, force),
    onSuccess: (summary) => {
      // Seed the cache directly - the mutation already returned the fresh summary, so
      // invalidating would trigger a second request for data we are holding.
      queryClient.setQueryData(['summary', documentId], summary);
    },
  });

  const startChat = useMutation({
    mutationFn: () =>
      createConversation({
        documentId: documentId as string,
        title: doc ? stripExtension(doc.filename) : undefined,
      }),
    onSuccess: (conversation) => navigate(`/chat/${conversation.id}`),
  });

  if (isLoading) {
    return (
      <div className="flex items-center justify-center gap-2 py-20 text-sm text-slate-500">
        <Spinner className="size-4 text-brand-600" />
        Loading document
      </div>
    );
  }

  if (isError || !doc) {
    return (
      <div className="space-y-4">
        <ErrorBanner message={describeError(docError, 'Could not load that document.')} />
        <Link to="/documents" className="text-sm font-medium text-brand-600">
          Back to documents
        </Link>
      </div>
    );
  }

  const summary = summaryQuery.data;
  const busy = generate.isPending;

  return (
    <div className="space-y-6">
      <div>
        <Link to="/documents" className="text-sm font-medium text-brand-600 hover:text-brand-700">
          &larr; Documents
        </Link>
        <div className="mt-3 flex flex-wrap items-start justify-between gap-4">
          <div>
            <h1 className="text-2xl font-semibold tracking-tight text-slate-900">
              {doc.filename}
            </h1>
            <p className="mt-1 text-sm text-slate-500">
              {formatBytes(doc.sizeBytes)}
              {doc.chunkCount != null && ` · ${doc.chunkCount} chunks`}
              {doc.characterCount != null &&
                ` · ${doc.characterCount.toLocaleString()} characters`}
              {' · '}
              {formatDateTime(doc.createdAt)}
            </p>
          </div>
          <div className="flex items-center gap-3">
            <StatusBadge status={doc.status} />
            <Button
              onClick={() => startChat.mutate()}
              loading={startChat.isPending}
              disabled={doc.status !== 'READY'}
            >
              Ask questions
            </Button>
          </div>
        </div>
      </div>

      {error && <ErrorBanner message={error} onDismiss={() => setError(null)} />}
      {startChat.isError && (
        <ErrorBanner message={describeError(startChat.error, 'Could not start a conversation.')} />
      )}

      {doc.status === 'FAILED' && (
        <ErrorBanner
          message={doc.failureReason ?? 'Processing failed for this document.'}
        />
      )}

      {doc.status !== 'READY' && doc.status !== 'FAILED' && (
        <div className="card flex items-center gap-3 px-4 py-4 text-sm text-slate-600">
          <Spinner className="size-4 text-brand-600" />
          <span>
            This document is still being processed. Summaries and questions become available
            once it is ready — this page updates itself.
          </span>
        </div>
      )}

      {doc.status === 'READY' && (
        <div className="card p-6">
          <div className="mb-5 flex flex-wrap items-center justify-between gap-3">
            <h2 className="text-lg font-semibold tracking-tight text-slate-900">Summary</h2>
            {summary ? (
              <Button variant="secondary" onClick={() => generate.mutate(true)} loading={busy}>
                Regenerate
              </Button>
            ) : (
              <Button onClick={() => generate.mutate(false)} loading={busy}>
                Generate summary
              </Button>
            )}
          </div>

          {generate.isError && (
            <div className="mb-4">
              <ErrorBanner message={describeError(generate.error, 'Summarisation failed.')} />
            </div>
          )}

          {busy && (
            <div className="flex items-center gap-2 py-8 text-sm text-slate-500">
              <Spinner className="size-4 text-brand-600" />
              {/* Setting the expectation matters: this reads every chunk, so it is slow by
                  nature and a silent spinner invites the user to reload mid-request. */}
              Reading every section and merging the findings. This can take a minute or two on a
              long report.
            </div>
          )}

          {!busy && summaryQuery.isLoading && (
            <div className="flex items-center gap-2 py-8 text-sm text-slate-500">
              <Spinner className="size-4 text-brand-600" />
              Checking for an existing summary
            </div>
          )}

          {!busy && !summaryQuery.isLoading && !summary && (
            <EmptyState
              title="No summary yet"
              description="Generate one to get an executive summary, key findings, risks and recommended actions."
            />
          )}

          {!busy && summary && (
            <div className="space-y-6">
              <div>
                <h3 className="text-base font-semibold text-slate-900">{summary.headline}</h3>
                <p className="mt-2 text-sm leading-relaxed whitespace-pre-line text-slate-700">
                  {summary.executiveSummary}
                </p>
              </div>

              <div className="grid gap-6 sm:grid-cols-2">
                <BulletList title="Key findings" items={summary.keyFindings} />
                <BulletList title="Risks" items={summary.risks} />
              </div>
              <BulletList title="Recommended actions" items={summary.recommendedActions} />

              {/* Provenance. Which model produced this and over how much of the document is
                  exactly what someone needs to judge how much to trust it. */}
              <p className="border-t border-slate-100 pt-4 text-xs text-slate-400">
                Generated by {summary.model}
                {summary.chunksConsidered != null &&
                  ` over ${summary.chunksConsidered} chunks`}{' '}
                on {formatDateTime(summary.createdAt)}
              </p>
            </div>
          )}
        </div>
      )}
    </div>
  );
}
