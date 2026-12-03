package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

/**
 * Tests reading the AI container's session events.
 *
 * @author Daniel Sagenschneider
 */
public class AiSessionLogicTest {

	@Test
	public void readsTheEventsOfTheSession() throws Exception {
		String id = "a".repeat(32);
		CountDownLatch received = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		AtomicReference<String> lastEventId = new AtomicReference<>();
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/api/sessions/" + id + "/events", (exchange) -> {
			lastEventId.set(exchange.getRequestHeaders().getFirst("Last-Event-ID"));
			exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
			exchange.sendResponseHeaders(200, 0);
			OutputStream output = exchange.getResponseBody();
			output.write(("id: 1\nevent: message\ndata: {\"text\":\"Hello\"}\n\n"
					+ "id: 2\nevent: done\ndata: {\"text\":\"Hello\"}\n\n").getBytes(StandardCharsets.UTF_8));
			output.flush();
			received.countDown();
			try {
				release.await(5, TimeUnit.SECONDS);
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
			exchange.close();
		});
		server.start();
		AiSessionLogic.AiSession session = new AiSessionLogic.AiSession(id,
				"http://127.0.0.1:" + server.getAddress().getPort());
		try {
			session.start();
			received.await(2, TimeUnit.SECONDS);
			AiEvents events = waitFor(session, 2);
			assertEquals(2, events.events.size());
			assertEquals("message", events.events.get(0).name);
			assertEquals("Hello", events.events.get(0).data.get("text").asString());
			assertEquals("done", events.events.get(1).name);
			assertEquals("0", lastEventId.get(), "Should ask for every event first");
		} finally {
			release.countDown();
			session.close();
			server.stop(0);
		}
	}

	private static AiEvents waitFor(AiSessionLogic.AiSession session, int count) throws InterruptedException {
		long giveUp = System.currentTimeMillis() + 3000;
		while (System.currentTimeMillis() < giveUp) {
			AiEvents events = session.poll(0);
			if (events.events.size() >= count) {
				return events;
			}
			Thread.sleep(20);
		}
		return session.poll(0);
	}
}
