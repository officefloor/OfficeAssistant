package net.officefloor.assistant;

import java.util.List;

/**
 * Events of an AI session, for the web interface to read.
 *
 * @author Daniel Sagenschneider
 */
public class AiEvents {

	/**
	 * Events after the one the web interface has already read.
	 */
	public final List<AiEvent> events;

	/**
	 * Identifier of the last event read from the AI container.
	 */
	public final long last;

	/**
	 * Whether the session has ended.
	 */
	public final boolean closed;

	/**
	 * Whether the AI container lost the session.
	 */
	public final boolean lost;

	/**
	 * Instantiate.
	 *
	 * @param events Events.
	 * @param last   Identifier of the last event.
	 * @param closed Whether the session has ended.
	 * @param lost   Whether the AI container lost the session.
	 */
	public AiEvents(List<AiEvent> events, long last, boolean closed, boolean lost) {
		this.events = events;
		this.last = last;
		this.closed = closed;
		this.lost = lost;
	}
}
