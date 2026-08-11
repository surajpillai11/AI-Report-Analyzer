import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { useNavigate, useParams } from 'react-router';
import {
  askQuestion,
  createConversation,
  deleteConversation,
  listConversations,
  listMessages,
  MAX_QUESTION_LENGTH,
} from '../api/chat';
import type { Citation, MessageResponse } from '../api/types';
import { Button } from '../components/Button';
import { EmptyState } from '../components/EmptyState';
import { ErrorBanner } from '../components/ErrorBanner';
import { Spinner } from '../components/Spinner';
import { formatRelative } from '../lib/format';
import { describeError } from '../lib/problem';

function CitationList({ citations }: { citations: Citation[] }) {
  const [open, setOpen] = useState(false);
  if (citations.length === 0) return null;

  return (
    <div className="mt-3 border-t border-slate-200 pt-3">
      <button
        onClick={() => setOpen((v) => !v)}
        className="text-xs font-medium text-brand-600 hover:text-brand-700"
        aria-expanded={open}
      >
        {open ? 'Hide' : 'Show'} {citations.length} source
        {citations.length === 1 ? '' : 's'}
      </button>

      {open && (
        <ul className="mt-2 space-y-2">
          {citations.map((citation, index) => (
            <li key={index} className="rounded-lg bg-slate-50 p-2.5 text-xs">
              <div className="mb-1 flex items-center gap-2 font-medium text-slate-700">
                <span>{citation.filename}</span>
                {citation.chunkIndex != null && (
                  <span className="text-slate-400">chunk {citation.chunkIndex}</span>
                )}
                {citation.score != null && (
                  <span className="ml-auto text-slate-400">
                    {(citation.score * 100).toFixed(0)}% match
                  </span>
                )}
              </div>
              <p className="leading-relaxed text-slate-600">{citation.excerpt}</p>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

/** A message plus the citations that produced it, when we have them locally. */
interface DisplayMessage extends MessageResponse {
  citations?: Citation[];
}

export function ChatPage() {
  const { conversationId } = useParams<{ conversationId?: string }>();
  const navigate = useNavigate();
  const queryClient = useQueryClient();

  const [question, setQuestion] = useState('');
  const [error, setError] = useState<string | null>(null);
  /**
   * Citations keyed by the assistant message index.
   *
   * The persisted message history has no citation column - the backend returns citations with
   * the live answer only. Rather than pretend otherwise, we keep them for the current session
   * and let them disappear on reload. Fabricating them from a second retrieval call would show
   * the user sources that did not actually produce the answer, which is worse than showing none.
   */
  const [citationsByIndex, setCitationsByIndex] = useState<Record<number, Citation[]>>({});
  const bottomRef = useRef<HTMLDivElement>(null);

  const conversations = useQuery({
    queryKey: ['conversations'],
    queryFn: listConversations,
  });

  const messages = useQuery({
    queryKey: ['messages', conversationId],
    queryFn: () => listMessages(conversationId as string),
    enabled: Boolean(conversationId),
  });

  // Reset per-session citations when switching conversations, otherwise indices from the
  // previous thread attach themselves to unrelated messages.
  useEffect(() => {
    setCitationsByIndex({});
  }, [conversationId]);

  const displayed: DisplayMessage[] = (messages.data ?? []).map((message, index) => {
    const citations = citationsByIndex[index];
    return citations ? { ...message, citations } : message;
  });

  useEffect(() => {
    bottomRef.current?.scrollIntoView({ behavior: 'smooth' });
  }, [displayed.length]);

  const ask = useMutation({
    mutationFn: (text: string) => askQuestion(conversationId as string, text),
    onSuccess: async (response) => {
      const refreshed = await queryClient.fetchQuery({
        queryKey: ['messages', conversationId],
        queryFn: () => listMessages(conversationId as string),
        // `staleTime: 0` is load-bearing, not defensive. `fetchQuery` honours the global
        // 30-second staleTime, so without this override it resolves straight from cache and
        // returns the message list from *before* the question - the user sends a question,
        // gets a successful response, and watches nothing appear in the thread.
        staleTime: 0,
      });
      // The answer is the last message, so attach its citations to that index.
      if (response.citations.length > 0 && refreshed.length > 0) {
        setCitationsByIndex((prev) => ({ ...prev, [refreshed.length - 1]: response.citations }));
      }
      void queryClient.invalidateQueries({ queryKey: ['conversations'] });
    },
  });

  const startNew = useMutation({
    mutationFn: () => createConversation({}),
    onSuccess: (conversation) => {
      void queryClient.invalidateQueries({ queryKey: ['conversations'] });
      navigate(`/chat/${conversation.id}`);
    },
  });

  const remove = useMutation({
    mutationFn: (id: string) => deleteConversation(id),
    onSuccess: (_result, id) => {
      void queryClient.invalidateQueries({ queryKey: ['conversations'] });
      if (id === conversationId) navigate('/chat');
    },
  });

  function handleSubmit(event: React.FormEvent) {
    event.preventDefault();
    const text = question.trim();
    if (!text || !conversationId || ask.isPending) return;
    setError(null);
    setQuestion('');
    ask.mutate(text, {
      onError: (caught) => {
        setError(describeError(caught, 'Could not get an answer.'));
        // Put the question back so a transient failure does not lose what they typed.
        setQuestion(text);
      },
    });
  }

  return (
    <div className="grid gap-6 lg:grid-cols-[260px_1fr]">
      <aside className="space-y-3">
        <Button onClick={() => startNew.mutate()} loading={startNew.isPending} className="w-full">
          New conversation
        </Button>

        <div className="card divide-y divide-slate-100 overflow-hidden">
          {conversations.isLoading ? (
            <div className="flex items-center gap-2 px-4 py-6 text-sm text-slate-500">
              <Spinner className="size-4 text-brand-600" />
              Loading
            </div>
          ) : (conversations.data ?? []).length === 0 ? (
            <p className="px-4 py-6 text-sm text-slate-500">No conversations yet.</p>
          ) : (
            (conversations.data ?? []).map((conversation) => (
              <div
                key={conversation.id}
                className={`group flex items-center gap-2 px-3 py-2.5 ${
                  conversation.id === conversationId ? 'bg-brand-50' : 'hover:bg-slate-50'
                }`}
              >
                <button
                  onClick={() => navigate(`/chat/${conversation.id}`)}
                  className="min-w-0 flex-1 text-left"
                >
                  <span className="block truncate text-sm font-medium text-slate-800">
                    {conversation.title || 'Untitled'}
                  </span>
                  <span className="text-xs text-slate-400">
                    {formatRelative(conversation.lastMessageAt ?? conversation.createdAt)}
                  </span>
                </button>
                <button
                  onClick={() => remove.mutate(conversation.id)}
                  className="rounded p-1 text-slate-400 opacity-0 transition-opacity
                    group-hover:opacity-100 hover:text-red-600 focus-visible:opacity-100"
                  aria-label={`Delete ${conversation.title || 'conversation'}`}
                >
                  &times;
                </button>
              </div>
            ))
          )}
        </div>
      </aside>

      <section className="card flex min-h-[32rem] flex-col">
        {!conversationId ? (
          <EmptyState
            title="Select a conversation"
            description="Pick one from the list, or start a new conversation to ask questions across all of your documents."
            action={
              <Button onClick={() => startNew.mutate()} loading={startNew.isPending}>
                New conversation
              </Button>
            }
          />
        ) : (
          <>
            <div className="flex-1 space-y-4 overflow-y-auto p-5">
              {messages.isLoading ? (
                <div className="flex items-center gap-2 text-sm text-slate-500">
                  <Spinner className="size-4 text-brand-600" />
                  Loading messages
                </div>
              ) : displayed.length === 0 ? (
                <EmptyState
                  title="Ask your first question"
                  description="Answers are grounded in the documents you have uploaded, and every answer shows the passages it came from."
                />
              ) : (
                displayed.map((message, index) => {
                  const isUser = message.role.toUpperCase() === 'USER';
                  return (
                    <div
                      key={index}
                      className={`flex ${isUser ? 'justify-end' : 'justify-start'}`}
                    >
                      <div
                        className={`max-w-[80%] rounded-2xl px-4 py-3 ${
                          isUser
                            ? 'bg-brand-600 text-white'
                            : 'border border-slate-200 bg-white text-slate-800'
                        }`}
                      >
                        <p className="text-sm leading-relaxed whitespace-pre-wrap">
                          {message.content}
                        </p>
                        {!isUser && message.citations && (
                          <CitationList citations={message.citations} />
                        )}
                      </div>
                    </div>
                  );
                })
              )}

              {ask.isPending && (
                <div className="flex justify-start">
                  <div className="flex items-center gap-2 rounded-2xl border border-slate-200
                    bg-white px-4 py-3 text-sm text-slate-500">
                    <Spinner className="size-4 text-brand-600" />
                    Searching your documents
                  </div>
                </div>
              )}
              <div ref={bottomRef} />
            </div>

            {error && (
              <div className="px-5 pb-3">
                <ErrorBanner message={error} onDismiss={() => setError(null)} />
              </div>
            )}

            <form onSubmit={handleSubmit} className="border-t border-slate-200 p-4">
              <div className="flex items-end gap-3">
                <textarea
                  value={question}
                  onChange={(e) => setQuestion(e.target.value)}
                  onKeyDown={(e) => {
                    // Enter sends, Shift+Enter makes a new line - the convention users expect
                    // from every chat interface.
                    if (e.key === 'Enter' && !e.shiftKey) {
                      e.preventDefault();
                      handleSubmit(e);
                    }
                  }}
                  rows={2}
                  maxLength={MAX_QUESTION_LENGTH}
                  placeholder="Ask something about your documents…"
                  className="input resize-none"
                  disabled={ask.isPending}
                />
                <Button type="submit" loading={ask.isPending} disabled={!question.trim()}>
                  Send
                </Button>
              </div>
              <p className="mt-2 text-xs text-slate-400">
                Enter to send · Shift+Enter for a new line
              </p>
            </form>
          </>
        )}
      </section>
    </div>
  );
}
