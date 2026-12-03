package net.officefloor.assistant;

import java.util.List;

/**
 * Status of the AI container, shown to the person.
 *
 * @author Daniel Sagenschneider
 */
public class AiStatus {

	/**
	 * A model the person may choose.
	 */
	public static class AiModel {

		/**
		 * Identifier of the model.
		 */
		public final String id;

		/**
		 * Plain name of the model.
		 */
		public final String name;

		/**
		 * Instantiate.
		 *
		 * @param id   Identifier of the model.
		 * @param name Plain name of the model.
		 */
		public AiModel(String id, String name) {
			this.id = id;
			this.name = name;
		}
	}

	/**
	 * Whether the AI container answered.
	 */
	public final boolean available;

	/**
	 * Plain message when the AI is not available, or <code>null</code>.
	 */
	public final String message;

	/**
	 * Version of the agent interface.
	 */
	public final String interfaceVersion;

	/**
	 * Provider, such as <code>claude</code>.
	 */
	public final String provider;

	/**
	 * Provider name shown to the person, such as <code>Claude</code>.
	 */
	public final String name;

	/**
	 * Plain words telling the person how to sign in, or <code>null</code>.
	 */
	public final String signInHint;

	/**
	 * Identifier of the model.
	 */
	public final String model;

	/**
	 * Plain name of the model, such as <code>Claude Opus 5.5</code>.
	 */
	public final String modelName;

	/**
	 * How the provider is paid for, <code>api_key</code> or
	 * <code>account</code>.
	 */
	public final String authMode;

	/**
	 * Whether the AI is signed in and ready.
	 */
	public final boolean ready;

	/**
	 * Image of the agent, as a data URI or address.
	 */
	public final String image;

	/**
	 * Models the person may choose.
	 */
	public final List<AiModel> models;

	/**
	 * Instantiate.
	 *
	 * @param available        Whether the AI container answered.
	 * @param message          Plain message when not available, or
	 *                         <code>null</code>.
	 * @param interfaceVersion Version of the agent interface.
	 * @param provider         Provider.
	 * @param name             Provider name.
	 * @param signInHint       Plain words telling the person how to sign in.
	 * @param model            Model identifier.
	 * @param modelName        Plain name of the model.
	 * @param authMode         How the provider is paid for.
	 * @param ready            Whether the AI is ready.
	 * @param image            Image of the agent.
	 * @param models           Models the person may choose.
	 */
	public AiStatus(boolean available, String message, String interfaceVersion, String provider, String name,
			String signInHint, String model, String modelName, String authMode, boolean ready, String image,
			List<AiModel> models) {
		this.available = available;
		this.message = message;
		this.interfaceVersion = interfaceVersion;
		this.provider = provider;
		this.name = name;
		this.signInHint = signInHint;
		this.model = model;
		this.modelName = modelName;
		this.authMode = authMode;
		this.ready = ready;
		this.image = image;
		this.models = models;
	}

	/**
	 * Creates the status for an AI that did not answer.
	 *
	 * @param message Plain message for the person.
	 * @return {@link AiStatus}.
	 */
	public static AiStatus unavailable(String message) {
		return new AiStatus(false, message, null, null, null, null, null, null, null, false, null, List.of());
	}
}
