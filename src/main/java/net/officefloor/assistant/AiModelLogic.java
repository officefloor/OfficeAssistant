package net.officefloor.assistant;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import net.officefloor.server.http.HttpHeader;
import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;

/**
 * Answers <code>POST /api/ai/model</code>: changes the model the AI uses.
 *
 * @author Daniel Sagenschneider
 */
public class AiModelLogic {

	/**
	 * Longest to wait for the AI to change its model.
	 */
	private static final Duration TIMEOUT = Duration.ofSeconds(10);

	/**
	 * Changes the model.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to read or write.
	 */
	public void setModel(ServerHttpConnection connection) throws IOException {
		byte[] body = connection.getRequest().getEntity().readAllBytes();
		String contentType = "application/json";
		HttpHeader header = connection.getRequest().getHeaders().getHeader("content-type");
		if ((header != null) && (header.getValue() != null)) {
			contentType = header.getValue();
		}
		try {
			HttpResponse<byte[]> response = AiClient.send(AiClient.getAiUrl(), "POST", "/api/model", body,
					contentType, TIMEOUT);
			connection.getResponse().setStatus(HttpStatus.getHttpStatus(response.statusCode()));
		} catch (Exception ex) {
			connection.getResponse().setStatus(HttpStatus.SERVICE_UNAVAILABLE);
			connection.getResponse().setContentType("application/json", StandardCharsets.UTF_8);
			connection.getResponse().getEntity()
					.write("{\"message\":\"Office Assistant is not ready. It may still be starting.\"}"
							.getBytes(StandardCharsets.UTF_8));
		}
	}
}
