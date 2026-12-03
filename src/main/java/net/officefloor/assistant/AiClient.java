package net.officefloor.assistant;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Calls the AI container, which is on the Docker network only.
 *
 * @author Daniel Sagenschneider
 */
public class AiClient {

	/**
	 * Environment variable naming the AI container's address.
	 */
	public static final String AI_URL_ENVIRONMENT_VARIABLE = "OFFICEASSISTANT_AI_URL";

	/**
	 * AI container address when not named, as in the image.
	 */
	public static final String DEFAULT_AI_URL = "http://officeassistant-ai:8080";

	/**
	 * Longest to wait to connect.
	 */
	private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);

	/**
	 * Shared client, as it is thread safe.
	 */
	private static final HttpClient CLIENT = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
			.connectTimeout(CONNECT_TIMEOUT).build();

	/**
	 * Obtains the AI container's address.
	 *
	 * @return Address, without a trailing slash.
	 */
	public static String getAiUrl() {
		String url = System.getenv(AI_URL_ENVIRONMENT_VARIABLE);
		if ((url == null) || url.isBlank()) {
			return DEFAULT_AI_URL;
		}
		return url.replaceAll("/+$", "");
	}

	/**
	 * Sends a request to the AI container.
	 *
	 * @param aiUrl       AI container address.
	 * @param method      HTTP method.
	 * @param path        Path on the AI container.
	 * @param body        Body, or <code>null</code>.
	 * @param contentType Content type of the body, or <code>null</code>.
	 * @param timeout     Longest to wait for the answer.
	 * @return Answer.
	 * @throws Exception If the AI container could not be reached.
	 */
	public static HttpResponse<byte[]> send(String aiUrl, String method, String path, byte[] body,
			String contentType, Duration timeout) throws Exception {
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(aiUrl + path)).timeout(timeout)
				.header("Accept", "application/json, text/html");
		if (body == null) {
			request.method(method, HttpRequest.BodyPublishers.noBody());
		} else {
			request.method(method, HttpRequest.BodyPublishers.ofByteArray(body));
			if (contentType != null) {
				request.header("Content-Type", contentType);
			}
		}
		return CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
	}

	/**
	 * Opens the AI container's event stream.
	 *
	 * @param aiUrl       AI container address.
	 * @param path        Path on the AI container.
	 * @param lastEventId Last event already received.
	 * @return Answer with the event stream.
	 * @throws Exception If the AI container could not be reached.
	 */
	public static HttpResponse<InputStream> open(String aiUrl, String path, long lastEventId) throws Exception {
		HttpRequest request = HttpRequest.newBuilder(URI.create(aiUrl + path))
				.header("Accept", "text/event-stream").header("Last-Event-ID", Long.toString(lastEventId)).GET()
				.build();
		return CLIENT.send(request, HttpResponse.BodyHandlers.ofInputStream());
	}
}
