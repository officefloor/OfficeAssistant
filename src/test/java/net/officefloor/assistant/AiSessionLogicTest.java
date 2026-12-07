package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

/**
 * Tests reading the AI container's session events.
 *
 * @author Daniel Sagenschneider
 */
public class AiSessionLogicTest {

	/**
	 * A turn's end starts the application, so a stand in is used, never opening
	 * a window.
	 */
	@BeforeEach
	public void standInApplication() {
		Application.use(new Application(new Application.Runner() {

			@Override
			public Application.Started run(Change.Trying trying) {
				return new Application.Started("stopped", null, null);
			}

			@Override
			public void stop() {
			}
		}, new Application.Window() {

			@Override
			public void open(String address, java.nio.file.Path certificate) {
			}

			@Override
			public void notice(Application.Notice notice) {
			}

			@Override
			public void close() {
			}
		}));
	}

	@AfterEach
	public void noApplication() {
		Application.use(null);
	}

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

	@Test
	public void keepsThePromptOnceItsTurnIsDone() {
		AiSessionLogic.AiSession session = new AiSessionLogic.AiSession("b".repeat(32), "http://127.0.0.1:1");
		java.time.Instant given = java.time.Instant.parse("2026-12-06T09:00:00Z");

		// What the AI said, as the page shows it
		session.prompted("Add an order page.", given);
		session.said("I added it.");
		session.said("Try it.");
		assertEquals(new Change.Prompt(given, "Add an order page.", "I added it.\n\nTry it."), session.turnEnded("Done"));
		assertNull(session.turnEnded("Done"), "Kept once");

		// Only the turn's end said anything
		session.prompted("Is it saved?", given);
		assertEquals(new Change.Prompt(given, "Is it saved?", "Yes."), session.turnEnded("Yes."));

		// A failed turn keeps nothing, as the person sends the prompt again
		session.prompted("Add a total.", given);
		session.said("Working on it.");
		assertNull(session.turnEnded(null));
		session.prompted("Add a total.", given);
		assertEquals(new Change.Prompt(given, "Add a total.", "Added."), session.turnEnded("Added."),
				"Nothing said before the failure");

		// No prompt, such as a turn started before OfficeAssistant restarted
		assertNull(session.turnEnded("Done"));
	}

	@Test
	public void keepsNothingOfOpeningTheConversation() {
		AiSessionLogic.AiSession session = new AiSessionLogic.AiSession("c".repeat(32), "http://127.0.0.1:1");
		java.time.Instant given = java.time.Instant.parse("2026-12-06T09:00:00Z");

		// The AI asks its first question, which is not the person's prompt
		session.opened();
		assertTrue(session.isOpening());
		session.said("What does your business do?");
		assertNull(session.turnEnded("Done"), "Not the person's prompt");
		assertFalse(session.isOpening(), "Opened once");

		// The person's answer is their own
		session.opened();
		session.prompted("We bake cakes.", given);
		assertFalse(session.isOpening());
		assertEquals(new Change.Prompt(given, "We bake cakes.", "Who orders them?"), session.turnEnded("Who orders them?"));
	}

	@Test
	public void endsASessionThePageStoppedReading() throws Exception {
		String read = "d".repeat(32);
		String unread = "e".repeat(32);
		CountDownLatch ended = new CountDownLatch(1);
		AtomicReference<String> endedPath = new AtomicReference<>();
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/api/sessions/", (exchange) -> {
			if ("DELETE".equals(exchange.getRequestMethod())) {
				endedPath.set(exchange.getRequestURI().getPath());
				ended.countDown();
			}
			exchange.sendResponseHeaders(204, -1);
			exchange.close();
		});
		server.start();
		String url = "http://127.0.0.1:" + server.getAddress().getPort();
		AiSessionLogic.AiSession kept = new AiSessionLogic.AiSession(read, url);
		AiSessionLogic.AiSession left = new AiSessionLogic.AiSession(unread, url);
		try {
			AiSessionLogic.keep(kept);
			AiSessionLogic.keep(left);
			java.time.Instant now = java.time.Instant.now();

			// Read a moment ago, as the page reads every second
			kept.poll(0);
			assertFalse(kept.isUnread(now.plusSeconds(60)));
			assertFalse(left.isUnread(now.plus(AiSessionLogic.UNREAD).minusSeconds(5)), "Not yet too long");

			// Ten minutes later, only the session still read is kept
			java.time.Instant later = now.plus(AiSessionLogic.UNREAD).plusSeconds(5);
			kept.readAt(later);
			AiSessionLogic.endUnread(later);
			assertTrue(AiSessionLogic.isKept(read));
			assertFalse(AiSessionLogic.isKept(unread), "The page went without saying so");
			assertTrue(left.poll(0).closed);

			// The AI is told, so its program for the session ends
			assertTrue(ended.await(3, TimeUnit.SECONDS));
			assertEquals("/api/sessions/" + unread, endedPath.get());
		} finally {
			AiSessionLogic.endUnread(java.time.Instant.now().plus(AiSessionLogic.UNREAD).plusSeconds(60));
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
