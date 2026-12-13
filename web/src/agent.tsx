/**
 * OfficeAssistant's own name and icon for the AI agent, whichever provider powers it.
 *
 * The provider is credited only as "Powered by", so OfficeAssistant never appears
 * to be the provider's own product.
 */

export const AGENT_NAME = 'AI Agent';

/** The credit for the provider, such as "Powered by Claude". */
export function poweredBy(provider: string | null | undefined): string | null {
  return provider ? `Powered by ${provider}` : null;
}

/** OfficeAssistant's own icon for the agent: a speech bubble. */
export function AgentIcon({ className }: { className: string }) {
  return (
    <svg className={`${className} agent-icon`} viewBox="0 0 32 32" aria-hidden="true" focusable="false">
      <circle className="agent-icon-back" cx="16" cy="16" r="16" />
      <path
        className="agent-icon-front"
        d="M9 10.5A2.5 2.5 0 0 1 11.5 8h9A2.5 2.5 0 0 1 23 10.5v6a2.5 2.5 0 0 1-2.5 2.5H15l-4 3.5V19h0.5A2.5 2.5 0 0 1 9 16.5z"
      />
      <circle className="agent-icon-back" cx="12.5" cy="13.5" r="1.25" />
      <circle className="agent-icon-back" cx="16" cy="13.5" r="1.25" />
      <circle className="agent-icon-back" cx="19.5" cy="13.5" r="1.25" />
    </svg>
  );
}
