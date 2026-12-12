package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

	/**
	 * Whether the events are kept open after they are sent, as the AI working
	 * on its turn, saying nothing.
	 */
	private volatile boolean hold = false;

	/**
	 * Whether the session was ended.
	 */
	private volatile boolean ended = false;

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
			} else if (path.endsWith("/events") && this.hold) {
				exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
				exchange.sendResponseHeaders(200, 0);
				exchange.getResponseBody().write(this.events.getBytes(StandardCharsets.UTF_8));
				exchange.getResponseBody().flush();
				try {
					// Only keep alives, until the session ends
					while (!this.ended) {
						exchange.getResponseBody().write(": keep alive\n\n".getBytes(StandardCharsets.UTF_8));
						exchange.getResponseBody().flush();
						Thread.sleep(50);
					}
				} catch (Exception ex) {
					// Closed by the release
				}
				exchange.close();
			} else if (path.endsWith("/events")) {
				send(exchange, 200, "text/event-stream", this.events);
			} else {
				if ("DELETE".equals(exchange.getRequestMethod())) {
					this.ended = true;
				}
				send(exchange, 204, "application/json", "");
			}
		});
		this.server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
		this.server.start();
		this.url = "http://127.0.0.1:" + this.server.getAddress().getPort();
	}

	@AfterEach
	public void tearDown() {
		ReleaseAi.silence = ReleaseAi.SILENCE;
		this.ended = true;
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


	@Test
	public void advisesInOneConversation() {
		List<String> asked = new CopyOnWriteArrayList<>();
		java.util.concurrent.atomic.AtomicInteger sessions = new java.util.concurrent.atomic.AtomicInteger();
		this.server.removeContext("/api/sessions");
		this.server.createContext("/api/sessions", (exchange) -> {
			String path = exchange.getRequestURI().getPath();
			String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
			String after = exchange.getRequestHeaders().getFirst("Last-Event-ID");
			if ("POST".equals(exchange.getRequestMethod()) && path.equals("/api/sessions")) {
				sessions.incrementAndGet();
				send(exchange, 201, "application/json", "{\"id\":\"" + SESSION + "\"}");
			} else if ("POST".equals(exchange.getRequestMethod()) && path.endsWith("/messages")) {
				asked.add(body);
				send(exchange, 202, "application/json", "");
			} else if (path.endsWith("/events")) {
				// Each turn's events follow on from the last
				StringBuilder events = new StringBuilder();
				for (int turn = 1; turn <= asked.size(); turn++) {
					events.append(event(turn * 2 - 1, "message", "{\"text\":\"Answer " + turn + "\"}"))
							.append(event(turn * 2, "done", "{}"));
				}
				String all = events.toString();
				if (after != null) {
					int from = all.indexOf("id: " + (Long.parseLong(after) + 1) + "\n");
					all = (from < 0) ? "" : all.substring(from);
				}
				send(exchange, 200, "text/event-stream", all);
			} else {
				if ("DELETE".equals(exchange.getRequestMethod())) {
					this.ended = true;
				}
				send(exchange, 204, "application/json", "");
			}
		});
		ReleaseAi ai = new ReleaseAi(this.url, () -> false);
		Release.Activity none = new Release.Activity() {

			@Override
			public void tool(String name) {
			}

			@Override
			public void said(String text) {
			}
		};
		assertEquals(new Release.Turn(null, "Answer 1"), ai.advise("cake-orders", "First", none));
		assertEquals(new Release.Turn(null, "Answer 2"), ai.advise("cake-orders", "Second", none), "Only its own answer");
		assertEquals(1, sessions.get(), "One conversation");
		assertFalse(this.ended, "Kept for the next question");
		ai.endAdvice();
		assertTrue(this.ended, "Ended as going live ends");
	}

	@Test
	public void endsTheTurnOfAnAiThatGoesSilent() {
		ReleaseAi.silence = java.time.Duration.ofMillis(500);
		this.hold = true;
		this.events = event(1, "message", "{\"text\":\"Next, the public endpoints.\"}");
		long start = System.nanoTime();
		Release.Turn turn = new ReleaseAi(this.url, () -> false).turn("cake-orders", "Release the change");
		assertEquals(new Release.Turn(ReleaseAi.SILENT, "Next, the public endpoints."), turn);
		assertTrue(this.ended, "Its session ended");
		assertTrue(System.nanoTime() - start < java.time.Duration.ofSeconds(5).toNanos(), "Ended once silent");
	}

	@Test
	public void testsRunningAreNotSilence() throws Exception {
		ReleaseAi.silence = java.time.Duration.ofMillis(300);
		this.hold = true;
		this.events = event(1, "tool", "{\"name\":\"check\",\"state\":\"started\"}");
		java.util.concurrent.atomic.AtomicBoolean testing = new java.util.concurrent.atomic.AtomicBoolean(true);
		java.util.concurrent.CompletableFuture<Release.Turn> turn = java.util.concurrent.CompletableFuture
				.supplyAsync(() -> new ReleaseAi(this.url, testing::get).turn("cake-orders", "Release the change"));
		Thread.sleep(1500);
		assertFalse(turn.isDone(), "Waits while the tests run");
		testing.set(false);
		assertEquals(ReleaseAi.SILENT, turn.get(5, java.util.concurrent.TimeUnit.SECONDS).reason());
	}

}
