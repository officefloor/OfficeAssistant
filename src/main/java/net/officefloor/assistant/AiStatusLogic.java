package net.officefloor.assistant;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import net.officefloor.web.ObjectResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Answers <code>GET /api/ai/status</code>: the AI's provider, model and sign in
 * state.
 * <p>
 * OfficeAssistant only shows this. The AI container manages its own sign in.
 *
 * @author Daniel Sagenschneider
 */
public class AiStatusLogic {

	/**
	 * Longest to wait for the AI status.
	 */
	private static final Duration TIMEOUT = Duration.ofSeconds(3);

	/**
	 * JSON mapper.
	 */
	private static final JsonMapper mapper = JsonMapper.builder().build();

	/**
	 * Answers the AI status.
	 *
	 * @param response {@link ObjectResponse} for the {@link AiStatus}.
	 */
	public static void getAiStatus(ObjectResponse<AiStatus> response) {
		response.send(getAiStatusFrom(AiClient.getAiUrl()));
	}

	/**
	 * Obtains the AI status from the address.
	 *
	 * @param aiUrl AI container address.
	 * @return {@link AiStatus}.
	 */
	static AiStatus getAiStatusFrom(String aiUrl) {
		try {
			HttpResponse<byte[]> response = AiClient.send(aiUrl, "GET", "/api/status", null, null, TIMEOUT);
			if (response.statusCode() != 200) {
				return AiStatus.unavailable("OfficeAssistant is not ready. Start it again.");
			}
			return parse(new String(response.body(), StandardCharsets.UTF_8));
		} catch (Exception ex) {
			return AiStatus.unavailable("OfficeAssistant is not ready. It may still be starting.");
		}
	}

	/**
	 * Reads the AI container's status.
	 *
	 * @param json Status answer.
	 * @return {@link AiStatus}.
	 */
	static AiStatus parse(String json) {
		try {
			JsonNode node = mapper.readTree(json);
			List<AiStatus.AiModel> models = new ArrayList<>();
			JsonNode modelsNode = node.path("models");
			if (modelsNode.isArray()) {
				for (JsonNode model : modelsNode) {
					models.add(new AiStatus.AiModel(model.path("id").asString(), model.path("name").asString()));
				}
			}
			return new AiStatus(true, null, node.path("interface").asString(), node.path("provider").asString(),
					node.path("name").asString(), node.path("signInHint").asString(), node.path("model").asString(),
					node.path("modelName").asString(), node.path("authMode").asString(),
					node.path("ready").asBoolean(), node.path("image").asString(), models);
		} catch (Exception ex) {
			return AiStatus.unavailable("OfficeAssistant is not working as it should. Start it again.");
		}
	}
}
