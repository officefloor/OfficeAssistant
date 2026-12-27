package net.officefloor.assistant;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;

/**
 * Answers <code>POST /api/ai/signin</code>: asks the AI container to show its own
 * sign in page in its own browser.
 * <p>
 * OfficeAssistant never opens or proxies the sign in page, and never handles
 * the credentials.
 *
 * @author Daniel Sagenschneider
 */
public class AiSignInLogic {

	/**
	 * Longest to wait for the AI to start its browser.
	 */
	private static final Duration TIMEOUT = Duration.ofSeconds(10);

	/**
	 * Asks the AI container to show its sign in page.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void signIn(ServerHttpConnection connection) throws IOException {
		try {
			HttpResponse<byte[]> response = AiClient.send(AiClient.getAiUrl(), "POST", "/api/signin", null, null,
					TIMEOUT);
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
