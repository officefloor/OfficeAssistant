// The words the person sees when the AI fails. The AI sends only a status or
// a fixed reason, as its interface says, so every word is chosen here.

// Why a turn failed, as the AI's error event gives it
const REASONS: Record<string, string> = {
  signed_out: 'Your AI needs you to sign in again. Press Sign in at the top, then send your message again.',
  billing: "Your AI's account could not pay for this. Check your account with the AI's provider, then try again.",
  busy: 'Your AI is busy right now. Wait a moment, then send your message again.',
  too_many_steps: 'Your AI stopped, as the change took many steps. Send "Continue" to carry on.',
  not_understood: 'Your AI could not take that request. Try saying it another way.',
  unanswered: 'Your AI stopped, as its question was not answered. Send your message again when you are ready.',
  tools_unavailable:
    'Your AI could not reach the tools that build your application. Close OfficeAssistant, then start it again.',
  failed: 'Your AI could not finish. Try again.'
};

// The words for a failed turn. A reason not known here is treated as failed.
export function turnFailure(reason: unknown): string {
  return (typeof reason === 'string' && Object.hasOwn(REASONS, reason)) ? REASONS[reason] : REASONS.failed;
}

// The words for a message the AI would not take
export function messageFailure(status: number): string {
  if (status === 409) {
    return REASONS.signed_out;
  }
  if (status === 404) {
    return 'This conversation has ended. Reload the page to start a new one.';
  }
  return 'Your message could not be sent. Try again.';
}

// The words for a change that could not be started
export function changeFailure(reason: unknown): string {
  if (reason === 'questions_unavailable') {
    return 'The questions for your change could not be read. Check you are online, then send again.';
  }
  return 'Your change could not be started. Try again.';
}

// The words for an answer the AI would not take
export function answerFailure(status: number): string {
  if (status === 404) {
    return 'That question is no longer waiting for an answer.';
  }
  return 'Your answer could not be sent. Try again.';
}
