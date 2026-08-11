export function ErrorBanner({ message, onDismiss }: { message: string; onDismiss?: () => void }) {
  return (
    // role="alert" makes assistive technology announce the failure immediately.
    <div
      role="alert"
      className="flex items-start gap-3 rounded-lg border border-red-200 bg-red-50 px-4 py-3
        text-sm text-red-800"
    >
      <span className="flex-1">{message}</span>
      {onDismiss && (
        <button
          onClick={onDismiss}
          className="text-red-500 hover:text-red-800"
          aria-label="Dismiss error"
        >
          &times;
        </button>
      )}
    </div>
  );
}
