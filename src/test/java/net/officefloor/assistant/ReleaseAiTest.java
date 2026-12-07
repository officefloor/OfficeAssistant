package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Tests the {@link ReleaseAi} tells what the AI does along its turn, so the
 * person sees each step of the release working.
 *
 * @author Daniel Sagenschneider
 */
public class ReleaseAiTest {

	private static final String SESSION = "0123456789abcdef0123456789abcdef";

	private HttpServer server;

	private String url;

	/**
	 * What the AI does in its turn, as server sent events.
	 */
	private String events = "";

	@BeforeEach
	public void setUp() throws Exception {
		this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		this.server.createContext("/api/sessions", (exchange) -> {
			String path = exchange.getRequestURI().getPath();
			exchange.getRequestBody().readAllBytes();
			if ("POST".equals(exchange.getRequestMethod()) && path.equals("/api/sessions")) {
				send(exchange, 201, "application/json", "{\"id\":\"" + SESSION + "\"}");
			} else if ("POST".equals(exchange.getRequestMethod()) && path.endsWith("/messages")) {
				send(exchange, 202, "application/json", "");
			} else if (path.endsWith("/events")) {
				send(exchange, 200, "text/event-stream", this.events);
			} else {
				send(exchange, 204, "application/json", "");
			}
		});
		this.server.start();
		this.url = "http://127.0.0.1:" + this.server.getAddress().getPort();
	}

	@AfterEach
	public void tearDown() {
		this.server.stop(0);
	}

	private static void send(HttpExchange exchange, int status, String type, String body) throws java.io.IOException {
		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().add("Content-Type", type);
		exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
		if (bytes.length > 0) {
			exchange.getResponseBody().write(bytes);
		}
		exchange.close();
	}

	private static String event(long id, String name, String data) {
		return "id: " + id + "\nevent: " + name + "\ndata: " + data + "\n\n";
	}

	@Test
	public void tellsWhatTheAiDoesAlongTheWay() {
		this.events = event(1, "message", "{\"text\":\"I am reading what you asked for.\"}")
				+ event(2, "tool", "{\"name\":\"build\",\"state\":\"started\"}")
				+ event(3, "message", "{\"text\":\"I wrote a test of the greeting.\"}")
				+ event(4, "tool", "{\"name\":\"check\",\"state\":\"started\"}")
				+ event(5, "done", "{\"text\":\"Done.\"}");
		List<String> told = new CopyOnWriteArrayList<>();
		Release.Turn turn = new ReleaseAi(this.url).turn("cake-orders", "Release the change", new Release.Activity() {

			@Override
			public void tool(String name) {
				told.add("tool " + name);
			}

			@Override
			public void said(String text) {
				told.add("said " + text);
			}
		});
		assertEquals(List.of("said I am reading what you asked for.", "tool build", "said I wrote a test of the greeting.",
				"tool check"), told);
		assertEquals(new Release.Turn(null, "I wrote a test of the greeting."), turn);
	}

}
