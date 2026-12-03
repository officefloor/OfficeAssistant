package net.officefloor.assistant;

import tools.jackson.databind.JsonNode;

/**
 * An event from the AI container's session.
 *
 * @author Daniel Sagenschneider
 */
public class AiEvent {

	/**
	 * Identifier of the event.
	 */
	public final long id;

	/**
	 * Name of the event.
	 */
	public final String name;

	/**
	 * Data of the event.
	 */
	public final JsonNode data;

	/**
	 * Instantiate.
	 *
	 * @param id   Identifier of the event.
	 * @param name Name of the event.
	 * @param data Data of the event.
	 */
	public AiEvent(long id, String name, JsonNode data) {
		this.id = id;
		this.name = name;
		this.data = data;
	}
}
