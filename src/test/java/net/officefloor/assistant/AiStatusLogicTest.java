package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

/**
 * Tests reading the AI container's status.
 *
 * @author Daniel Sagenschneider
 */
public class AiStatusLogicTest {

	private static final String STATUS = "{\"interface\":\"1\",\"provider\":\"claude\",\"name\":\"Claude\","
			+ "\"signInHint\":\"Sign in with your Claude account.\","
			+ "\"model\":\"claude-opus-5-5\",\"modelName\":\"Claude Opus 5.5\",\"authMode\":\"account\","
			+ "\"ready\":true,\"image\":\"data:image/svg+xml;base64,AAA\","
			+ "\"models\":[{\"id\":\"claude-opus-5-5\",\"name\":\"Claude Opus 5.5\"},"
			+ "{\"id\":\"claude-sonnet-5-5\",\"name\":\"Claude Sonnet 5.5\"}]}";

	@Test
	public void readsTheStatus() {
		AiStatus status = AiStatusLogic.parse(STATUS);

		assertTrue(status.available);
		assertEquals("1", status.interfaceVersion);
		assertEquals("claude", status.provider);
		assertEquals("Claude", status.name);
		assertEquals("Sign in with your Claude account.", status.signInHint);
		assertEquals("claude-opus-5-5", status.model);
		assertEquals("Claude Opus 5.5", status.modelName);
		assertEquals("account", status.authMode);
		assertTrue(status.ready);
		assertEquals("data:image/svg+xml;base64,AAA", status.image);
		assertEquals(2, status.models.size());
		assertEquals("claude-sonnet-5-5", status.models.get(1).id);
		assertEquals("Claude Sonnet 5.5", status.models.get(1).name);
	}

	@Test
	public void unreadableAnswerIsNotAvailable() {
		AiStatus status = AiStatusLogic.parse("not json");

		assertFalse(status.available);
		assertFalse(status.ready);
		assertTrue(status.message != null && !status.message.isBlank());
	}

	@Test
	public void asksTheAiContainer() throws Exception {
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/api/status", (exchange) -> {
			byte[] body = STATUS.getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(200, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		server.start();
		try {
			AiStatus status = AiStatusLogic.getAiStatusFrom("http://127.0.0.1:" + server.getAddress().getPort());

			assertTrue(status.available);
			assertEquals("Claude Opus 5.5", status.modelName);
			assertTrue(status.ready);
		} finally {
			server.stop(0);
		}
	}

	@Test
	public void missingAiIsNotAvailable() {
		AiStatus status = AiStatusLogic.getAiStatusFrom("http://127.0.0.1:1");

		assertFalse(status.available);
		assertFalse(status.ready);
		assertTrue(status.message != null && !status.message.isBlank());
	}
}
